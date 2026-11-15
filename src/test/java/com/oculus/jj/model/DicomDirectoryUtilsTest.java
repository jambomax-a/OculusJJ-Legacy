package com.oculus.jj.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Sequence;
import org.dcm4che3.data.UID;
import org.dcm4che3.data.VR;
import org.dcm4che3.io.DicomOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DicomDirectoryUtilsTest {

    @TempDir Path tempDirectory;

    @Test
    void readsOnlyExistingReferencedFilesAndRejectsDirectoryEscapes() throws Exception {
        Path imageDirectory = Files.createDirectories(tempDirectory.resolve("IMAGES"));
        Path referencedImage = Files.write(imageDirectory.resolve("IMG0001"), "image".getBytes(StandardCharsets.UTF_8));
        Files.write(tempDirectory.resolve("unreferenced.txt"), "ignore".getBytes(StandardCharsets.UTF_8));
        writeDicomDir(tempDirectory.resolve("DICOMDIR"), Arrays.asList("IMAGES", "IMG0001"), Arrays.asList("..", "outside.dcm"));

        List<Path> results = DicomDirectoryUtils.referencedFiles(tempDirectory);

        assertEquals(Collections.singletonList(referencedImage), results);
    }

    @Test
    void returnsEmptyWhenDicomDirIsAbsent() throws Exception {
        assertTrue(DicomDirectoryUtils.referencedFiles(tempDirectory).isEmpty());
    }

    private void writeDicomDir(Path output, List<String> validId, List<String> invalidId) throws Exception {
        Attributes dataset = new Attributes();
        Sequence records = dataset.newSequence(0x00041220, 2);
        Attributes valid = new Attributes();
        valid.setString(0x00041500, VR.CS, validId.toArray(new String[0]));
        records.add(valid);
        Attributes escaped = new Attributes();
        escaped.setString(0x00041500, VR.CS, invalidId.toArray(new String[0]));
        records.add(escaped);

        Attributes fmi = new Attributes();
        fmi.setString(0x00020002, VR.UI, UID.MediaStorageDirectoryStorage);
        fmi.setString(0x00020003, VR.UI, "1.2.3.4.5");
        fmi.setString(0x00020010, VR.UI, UID.ExplicitVRLittleEndian);
        try (DicomOutputStream stream = new DicomOutputStream(output.toFile())) {
            stream.writeDataset(fmi, dataset);
            stream.finish();
        }
    }
}
