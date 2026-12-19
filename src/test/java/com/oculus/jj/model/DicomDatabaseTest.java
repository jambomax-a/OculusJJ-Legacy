package com.oculus.jj.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Tag;
import org.dcm4che3.data.UID;
import org.dcm4che3.data.VR;
import org.dcm4che3.io.DicomOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DicomDatabaseTest {

    @Test
    void routingValueMatcherSupportsCaseInsensitiveExactAndWildcardRules() {
        assertTrue(DicomDatabase.routingValueMatches("CT", "ct"));
        assertTrue(DicomDatabase.routingValueMatches("CT Chest", "CT*"));
        assertTrue(DicomDatabase.routingValueMatches("PAT-001", "pat-*1"));
        assertFalse(DicomDatabase.routingValueMatches("MR Brain", "CT*"));
        assertFalse(DicomDatabase.routingValueMatches("CT", "CT*MR"));
    }

    @Test
    void importSkipsDuplicateSopInstanceUidAndDoesNotDuplicateDatabaseRows(@TempDir Path tempDir) throws Exception {
        Path dbDir = tempDir.resolve("db");
        Files.createDirectories(dbDir);
        DicomDatabase db = DicomDatabase.databaseAtPath(dbDir.toString());
        try {
            Path dcm1 = tempDir.resolve("sample1.dcm");
            Path dcm2Copy = tempDir.resolve("sample1_copy.dcm");
            writeMinimalDicom(dcm1, "1.2.840.10008.1.2.3.100", "1.2.840.10008.1.2.3.101", "1.2.840.10008.1.2.3.102");
            Files.copy(dcm1, dcm2Copy);

            db.resetImportSessionStats();
            db.addFilesAtPaths(Collections.singletonList(dcm1.toString()), false, true, false, false, true, true);
            assertEquals(1, db.getStudies().size());
            assertEquals(1, db.getStudies().get(0).getNumberOfImages());
            assertEquals(0, db.getSessionDuplicatesSkipped());

            // 同一SOPInstanceUIDの別パスファイルを再度インポートしても増えないこと
            db.addFilesAtPaths(Collections.singletonList(dcm2Copy.toString()), false, true, false, false, true, true);
            assertEquals(1, db.getStudies().size());
            assertEquals(1, db.getStudies().get(0).getNumberOfImages());
            assertEquals(1, db.getSessionDuplicatesSkipped());

            // copyFilesThread経由（copyFiles=true）でも重複コピーが作成されないこと
            Map<String, Object> opts = new HashMap<>();
            opts.put("filesInput", Collections.singletonList(dcm2Copy.toString()));
            opts.put("copyFiles", true);
            opts.put("onlyDICOM", true);
            db.copyFilesThread(opts);

            assertEquals(1, db.getStudies().size());
            assertEquals(1, db.getStudies().get(0).getNumberOfImages());
            assertEquals(2, db.getSessionDuplicatesSkipped());
            assertFalse(Files.exists(dbDir.resolve("DATA.noindex").resolve("Imported")));
        } finally {
            db.close();
        }
    }

    @Test
    void importSkipsDuplicateFilesEvenWhenUidsAreMissing(@TempDir Path tempDir) throws Exception {
        Path dbDir = tempDir.resolve("db_nouid");
        Files.createDirectories(dbDir);
        DicomDatabase db = DicomDatabase.databaseAtPath(dbDir.toString());
        try {
            Path noUid1 = tempDir.resolve("nouid1.dcm");
            Path noUid2 = tempDir.resolve("nouid2.dcm");
            writeMinimalDicom(noUid1, null, "1.2.840.10008.1.2.3.201", null);
            Files.copy(noUid1, noUid2);

            db.resetImportSessionStats();
            db.addFilesAtPaths(Collections.singletonList(noUid1.toString()), false, true, false, false, true, true);
            db.addFilesAtPaths(Collections.singletonList(noUid2.toString()), false, true, false, false, true, true);

            assertEquals(1, db.getStudies().size());
            assertEquals(1, db.getStudies().get(0).getNumberOfImages());
            assertEquals(1, db.getSessionDuplicatesSkipped());

            Set<String> batchSeen = new HashSet<>();
            assertTrue(db.isDuplicateForImport(noUid1.toFile(), batchSeen));
        } finally {
            db.close();
        }
    }

    @Test
    void copyFilesThreadUsesHorosNumberedSubfolderAndResolvesCompletePath(@TempDir Path tempDir) throws Exception {
        Path dbDir = tempDir.resolve("db_horos");
        Files.createDirectories(dbDir);
        DicomDatabase db = DicomDatabase.databaseAtPath(dbDir.toString());
        try {
            Path src = tempDir.resolve("original_name.dcm");
            writeMinimalDicom(src, "1.2.840.10008.1.2.3.300", "1.2.840.10008.1.2.3.301", "1.2.840.10008.1.2.3.302");

            Map<String, Object> opts = new HashMap<>();
            opts.put("filesInput", Collections.singletonList(src.toString()));
            opts.put("copyFiles", true);
            opts.put("onlyDICOM", true);
            db.copyFilesThread(opts);

            Path expectedFile = dbDir.resolve("DATABASE.noindex").resolve("10000").resolve("1.dcm");
            assertTrue(Files.isRegularFile(expectedFile));
            assertFalse(Files.exists(dbDir.resolve("DATABASE.noindex").resolve("Imported")));

            DicomImage image = db.findImageByUIDs(
                    "1.2.840.10008.1.2.3.300", "1.2.840.10008.1.2.3.301", "1.2.840.10008.1.2.3.302");
            assertEquals("1.dcm", image.path());
            String resolved = DicomImage.completePathForLocalPath(image.path(), dbDir.toString());
            assertEquals(expectedFile.toAbsolutePath().toString(), resolved);
            assertTrue(Files.isRegularFile(Paths.get(resolved)));
        } finally {
            db.close();
        }
    }

    @Test
    void importFilesFromIncomingDirUsesHorosNumberedSubfolderAndSkipsDuplicates(@TempDir Path tempDir) throws Exception {
        Path dbDir = tempDir.resolve("db_incoming");
        Files.createDirectories(dbDir);
        DicomDatabase db = DicomDatabase.databaseAtPath(dbDir.toString());
        try {
            Path incomingDir = Paths.get(db.incomingDirPath());
            Files.createDirectories(incomingDir);
            Path incoming1 = incomingDir.resolve("1.2.840.10008.99.10");
            writeMinimalDicom(incoming1, "1.2.840.10008.1.2.3.400", "1.2.840.10008.1.2.3.401", "1.2.840.10008.1.2.3.402");

            db.resetImportSessionStats();
            int imported = db.importFilesFromIncomingDir(false, 0);
            assertEquals(1, imported);

            Path expectedFile = dbDir.resolve("DATABASE.noindex").resolve("10000").resolve("1.dcm");
            assertTrue(Files.isRegularFile(expectedFile));
            assertFalse(Files.exists(incoming1));

            // 同一SOPInstanceUIDを再度INCOMINGに置いても連番ファイルが増えずスキップされること
            Path incomingDup = incomingDir.resolve("1.2.840.10008.99.10.dup");
            Files.copy(expectedFile, incomingDup);
            int importedDup = db.importFilesFromIncomingDir(false, 0);
            assertEquals(0, importedDup);
            assertEquals(1, db.getSessionDuplicatesSkipped());
            assertFalse(Files.exists(incomingDup));
            assertFalse(Files.exists(dbDir.resolve("DATABASE.noindex").resolve("10000").resolve("2.dcm")));
        } finally {
            db.close();
        }
    }

    @Test
    void seriesThumbnailPersistsAcrossReload(@TempDir Path tempDir) throws Exception {
        Path dbDir = tempDir.resolve("db_thumb");
        Files.createDirectories(dbDir);
        DicomDatabase db = DicomDatabase.databaseAtPath(dbDir.toString());
        DicomDatabase reloaded = null;
        try {
            Path dcm = tempDir.resolve("thumb_sample.dcm");
            String studyUid = "1.2.840.10008.1.2.3.500";
            String seriesUid = "1.2.840.10008.1.2.3.501";
            String sopUid = "1.2.840.10008.1.2.3.502";
            writeMinimalDicom(dcm, studyUid, seriesUid, sopUid);
            db.addFilesAtPaths(Collections.singletonList(dcm.toString()), false, true, false, false, true, true);

            byte[] sampleThumbnail = new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x01, 0x02, 0x03 };
            assertTrue(db.updateSeriesThumbnail(seriesUid, sampleThumbnail));

            // 別インスタンスで再読み込みしても thumbnail が保持されていること
            reloaded = DicomDatabase.databaseAtPath(dbDir.toString());
            List<DicomStudy> studies = reloaded.getStudies();
            assertEquals(1, studies.size());
            reloaded.loadSeriesForStudyIfNeeded(studies.get(0));
            DicomSeries reloadedSeries = studies.get(0).getSeriesByUID(seriesUid);
            assertArrayEquals(sampleThumbnail, reloadedSeries.getThumbnail());
        } finally {
            if (reloaded != null) {
                reloaded.close();
            }
            db.close();
        }
    }

    private static void writeMinimalDicom(Path target, String studyUid, String seriesUid, String sopUid)
            throws Exception {
        Attributes attrs = new Attributes();
        attrs.setString(Tag.SOPClassUID, VR.UI, UID.SecondaryCaptureImageStorage);
        if (sopUid != null) {
            attrs.setString(Tag.SOPInstanceUID, VR.UI, sopUid);
        }
        if (studyUid != null) {
            attrs.setString(Tag.StudyInstanceUID, VR.UI, studyUid);
        }
        if (seriesUid != null) {
            attrs.setString(Tag.SeriesInstanceUID, VR.UI, seriesUid);
        }
        attrs.setString(Tag.PatientName, VR.PN, "Test^Dog");
        attrs.setString(Tag.PatientID, VR.LO, "DOG-001");
        attrs.setString(Tag.Modality, VR.CS, "OT");
        attrs.setInt(Tag.Rows, VR.US, 2);
        attrs.setInt(Tag.Columns, VR.US, 2);
        attrs.setInt(Tag.SamplesPerPixel, VR.US, 1);
        attrs.setString(Tag.PhotometricInterpretation, VR.CS, "MONOCHROME2");
        attrs.setInt(Tag.BitsAllocated, VR.US, 8);
        attrs.setInt(Tag.BitsStored, VR.US, 8);
        attrs.setInt(Tag.HighBit, VR.US, 7);
        attrs.setInt(Tag.PixelRepresentation, VR.US, 0);
        attrs.setBytes(Tag.PixelData, VR.OB, new byte[] { 0, 1, 2, 3 });

        Attributes fmi = sopUid != null ? attrs.createFileMetaInformation(UID.ExplicitVRLittleEndian) : null;
        try (DicomOutputStream dos = new DicomOutputStream(new File(target.toString()))) {
            if (fmi != null) {
                dos.writeDataset(fmi, attrs);
            } else {
                dos.writeDataset(null, attrs);
            }
        }
    }
}
