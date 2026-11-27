package com.oculus.jj.model;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Tag;
import org.dcm4che3.data.VR;
import org.dcm4che3.io.DicomOutputStream;
import org.dcm4che3.net.Association;
import org.dcm4che3.net.PDVInputStream;
import org.dcm4che3.net.Status;
import org.dcm4che3.net.pdu.PresentationContext;
import org.dcm4che3.net.service.BasicCStoreSCP;
import org.dcm4che3.util.SafeClose;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
/**
 * DicomStoreSCP - DICOM C-STORE SCP (Listener)
 */
public class DicomStoreSCP extends BasicCStoreSCP {
    private static final Logger logger = LoggerFactory.getLogger(DicomStoreSCP.class);
    public DicomStoreSCP(String... sopClasses) {
        super(sopClasses);
    }
    private File getStorageDir() {
        DicomDatabase db = DicomDatabase.activeLocalDatabase();
        if (db == null) {
            db = DicomDatabase.defaultDatabase();
        }
        if (db != null) {
            File dir = new File(db.incomingDirPath());
            if (!dir.exists()) {
                dir.mkdirs();
            }
            return dir;
        }
        return new File("Incoming"); // Fallback
    }
    /**
     * ファイル名にDICOM拡張子(.dcm/.ima)がない場合、.dcmを付与する。
     */
    private static String ensureDcmExtension(String filename) {
        if (filename == null || filename.isEmpty()) return filename;
        String lower = filename.toLowerCase();
        if (lower.endsWith(".dcm") || lower.endsWith(".ima")) {
            return filename; // Already DICOM extension
        }
        // DICOM UID (例: 1.2.392...1, .2, .3) は末尾の .数字 もUIDの一部なので削らず .dcm を付与する
        return filename + ".dcm";
    }
    private static void moveWithRetry(java.nio.file.Path src, java.nio.file.Path dst) throws IOException {
        IOException lastEx = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                try {
                    Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            } catch (IOException ex) {
                lastEx = ex;
                try { Thread.sleep(50); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            }
        }
        throw lastEx;
    }

    @Override
    protected void store(Association as, PresentationContext pc, Attributes rq,
            PDVInputStream data, Attributes rsp) throws IOException {
        DicomService.getInstance().recordScpCall();
        String iuid = rq.getString(0x00001000); // AffectedSOPInstanceUID
        String cuid = rq.getString(0x00000002); // AffectedSOPClassUID
        String tsuid = pc.getTransferSyntax();
        File storageDir = getStorageDir();
        String rawFilename = iuid != null ? iuid : UUID.randomUUID().toString();
        // UIDベースの名前には拡張子がないため、.dcm を付与（DICOMファイル保存に必要）
        String safeFilename = ensureDcmExtension(rawFilename);
        File file = new File(storageDir, safeFilename);
        if (file.exists() && !com.oculus.jj.config.AppPreferences.getBool("listener.replaceExisting", false)) {
            data.copyTo(new OutputStream() {
                @Override
                public void write(int b) {
                }

                @Override
                public void write(byte[] b, int off, int len) {
                }
            });
            DicomService.getInstance().recordScpSkipped();
            rsp.setInt(0x00000900, VR.US, Status.Success);
            return;
        }
        File temporary = new File(storageDir,
                "." + safeFilename + ".part-" + Long.toHexString(System.nanoTime()) + "-" + Thread.currentThread().getId());
        try {
            try (DicomOutputStream out = new DicomOutputStream(temporary)) {
                Attributes fmi = as.createFileMetaInformation(iuid, cuid, tsuid);
                if (fmi != null) {
                    out.writeFileMetaInformation(fmi);
                    data.copyTo(out);
                } else {
                    out.writeFileMetaInformation(new Attributes());
                    data.copyTo(out);
                }
            }
            moveWithRetry(temporary.toPath(), file.toPath());
            DicomService.getInstance().recordScpSaved();
            javax.swing.SwingUtilities.invokeLater(() -> {
                DicomDatabase db = DicomDatabase.activeLocalDatabase();
                if (db != null) {
                    db.initiateImportFilesFromIncomingDirUnlessAlreadyImporting();
                }
            });
            rsp.setInt(0x00000900, VR.US, Status.Success); // Status
        } catch (Exception e) {
            try { Files.deleteIfExists(temporary.toPath()); } catch (Exception ignored) { }
            DicomService.getInstance().recordScpError();
            logger.error("C-STORE SCP failed for iuid={} cuid={} tsuid={}", iuid, cuid, tsuid, e);
            DicomService.getInstance().setLastStoreError(e.getClass().getSimpleName() + ": " + e.getMessage());
            rsp.setInt(0x00000900, VR.US, Status.ProcessingFailure); // Status
        }
    }
}