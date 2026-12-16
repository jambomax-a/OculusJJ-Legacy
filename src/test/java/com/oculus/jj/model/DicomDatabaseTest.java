package com.oculus.jj.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Tag;
import org.dcm4che3.data.UID;
import org.dcm4che3.data.VR;
import org.dcm4che3.io.DicomOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DicomDatabaseTest {

    @TempDir
    Path tempDir;

    @Test
    void routingValueMatcherSupportsCaseInsensitiveExactAndWildcardRules() {
        assertTrue(DicomDatabase.routingValueMatches("CT", "ct"));
        assertTrue(DicomDatabase.routingValueMatches("CT Chest", "CT*"));
        assertTrue(DicomDatabase.routingValueMatches("PAT-001", "pat-*1"));
        assertFalse(DicomDatabase.routingValueMatches("MR Brain", "CT*"));
        assertFalse(DicomDatabase.routingValueMatches("CT", "CT*MR"));
    }

    @Test
    void duplicateImportCheckSkipsSecondCopyOfSameSopInstanceUid() throws Exception {
        Path dbRoot = Files.createDirectories(tempDir.resolve("db"));
        DicomDatabase db = DicomDatabase.databaseAtPath(dbRoot.toString());
        try {
            Path srcDcm = tempDir.resolve("sample.dcm");
            Attributes ds = new Attributes();
            ds.setString(Tag.SOPClassUID, VR.UI, UID.SecondaryCaptureImageStorage);
            ds.setString(Tag.SOPInstanceUID, VR.UI, "1.2.840.99999.1.1");
            ds.setString(Tag.StudyInstanceUID, VR.UI, "1.2.840.99999.1");
            ds.setString(Tag.SeriesInstanceUID, VR.UI, "1.2.840.99999.1.0");
            ds.setString(Tag.PatientName, VR.PN, "Test^Dog");
            Attributes fmi = ds.createFileMetaInformation(UID.ExplicitVRLittleEndian);
            try (DicomOutputStream dos = new DicomOutputStream(srcDcm.toFile())) {
                dos.writeDataset(fmi, ds);
            }

            File srcFile = srcDcm.toFile();
            Set<String> seen = new HashSet<>();
            assertFalse(db.isAlreadyImportedDicomFile(srcFile, seen));
            // Same SOPInstanceUID within the same import batch is skipped
            assertTrue(db.isAlreadyImportedDicomFile(srcFile, seen));

            // After adding to DB, a new import session also detects and skips it
            db.addFilesAtPaths(java.util.Collections.singletonList(srcFile.getAbsolutePath()));
            assertTrue(db.isAlreadyImportedDicomFile(srcFile, new HashSet<String>()));
        } finally {
            db.close();
        }
    }
}
