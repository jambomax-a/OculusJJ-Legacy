package com.oculus.jj.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oculus.jj.config.AppPreferences;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Sequence;
import org.dcm4che3.data.Tag;
import org.dcm4che3.data.VR;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DicomWebTest {

    @Test
    void dicomJsonRoundTripPreservesMetadataAndSequences() throws Exception {
        Attributes original = new Attributes();
        original.setString(Tag.PatientName, VR.PN, "Pochi^Inu");
        original.setString(Tag.PatientID, VR.LO, "VET-001");
        original.setString(Tag.StudyDate, VR.DA, "20261210");
        original.setInt(Tag.NumberOfStudyRelatedInstances, VR.IS, 42);
        original.setDouble(Tag.PixelSpacing, VR.DS, 0.5, 0.5);
        Sequence seq = original.newSequence(Tag.ReferencedSeriesSequence, 1);
        Attributes item = new Attributes();
        item.setString(Tag.SeriesInstanceUID, VR.UI, "1.2.3.4.5");
        seq.add(item);

        String json = DicomJsonUtils.toJsonArray(Collections.singletonList(original));
        List<Attributes> parsed = DicomJsonUtils.fromJsonArray(json);

        assertEquals(1, parsed.size());
        Attributes decoded = parsed.get(0);
        assertEquals("Pochi^Inu", decoded.getString(Tag.PatientName));
        assertEquals("VET-001", decoded.getString(Tag.PatientID));
        assertEquals("20261210", decoded.getString(Tag.StudyDate));
        assertEquals(42, decoded.getInt(Tag.NumberOfStudyRelatedInstances, -1));
        assertArrayEquals(new double[] { 0.5, 0.5 }, decoded.getDoubles(Tag.PixelSpacing), 1e-6);
        assertEquals("1.2.3.4.5", decoded.getNestedDataset(Tag.ReferencedSeriesSequence).getString(Tag.SeriesInstanceUID));
    }

    @Test
    void multipartRelatedCodecPreservesBinaryPayloads() throws Exception {
        byte[] p1 = new byte[] { 0x00, 0x01, 0x0D, 0x0A, (byte) 0xFF, 0x44, 0x49, 0x43, 0x4D };
        byte[] p2 = "DICOM-SECOND-PAYLOAD\r\n--fake".getBytes(StandardCharsets.UTF_8);
        String boundary = MultipartRelatedCodec.generateBoundary();

        byte[] encoded = MultipartRelatedCodec.buildDicomMultipart(Arrays.asList(p1, p2), boundary);
        List<MultipartRelatedCodec.Part> parts = MultipartRelatedCodec.parseMultipartRelated(
                encoded, "multipart/related; type=\"application/dicom\"; boundary=" + boundary);

        assertEquals(2, parts.size());
        assertEquals("application/dicom", parts.get(0).getContentType());
        assertArrayEquals(p1, parts.get(0).getBody());
        assertArrayEquals(p2, parts.get(1).getBody());
    }

    @Test
    void dicomWebClientSupportsQidoWadoStowWithBearerAuth(@TempDir Path tempDir) throws Exception {
        AtomicReference<String> receivedAuth = new AtomicReference<>();
        AtomicReference<byte[]> storedPayload = new AtomicReference<>();

        Attributes studyAttr = new Attributes();
        studyAttr.setString(Tag.StudyInstanceUID, VR.UI, "1.2.840.10008.99.1");
        studyAttr.setString(Tag.PatientName, VR.PN, "Tama^Cat");
        studyAttr.setString(Tag.PatientID, VR.LO, "CAT-77");
        studyAttr.setString(Tag.ModalitiesInStudy, VR.CS, "CT");
        String qidoJson = DicomJsonUtils.toJsonArray(Collections.singletonList(studyAttr));

        byte[] sampleDicom = new byte[] { 0x44, 0x49, 0x43, 0x4D, 0x01, 0x02, 0x03 };

        HttpServer mockServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        mockServer.createContext("/dicom-web/studies", exchange -> {
            receivedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("GET".equalsIgnoreCase(method) && "/dicom-web/studies".equals(path)) {
                byte[] bytes = qidoJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/dicom+json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            } else if ("GET".equalsIgnoreCase(method) && path.endsWith("/1.2.840.10008.99.1")) {
                String boundary = "testBoundary123";
                byte[] mp = MultipartRelatedCodec.buildDicomMultipart(Collections.singletonList(sampleDicom), boundary);
                exchange.getResponseHeaders().set("Content-Type",
                        "multipart/related; type=\"application/dicom\"; boundary=\"" + boundary + "\"");
                exchange.sendResponseHeaders(200, mp.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(mp);
                }
            } else if ("POST".equalsIgnoreCase(method)) {
                byte[] reqBody = readAllBytes(exchange.getRequestBody());
                String ct = exchange.getRequestHeaders().getFirst("Content-Type");
                List<MultipartRelatedCodec.Part> parts = MultipartRelatedCodec.parseMultipartRelated(reqBody, ct);
                if (!parts.isEmpty()) {
                    storedPayload.set(parts.get(0).getBody());
                }
                byte[] ok = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/dicom+json");
                exchange.sendResponseHeaders(200, ok.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(ok);
                }
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
            exchange.close();
        });
        mockServer.start();

        try {
            int port = mockServer.getAddress().getPort();
            DicomNode node = new DicomNode();
            node.setName("Mock DICOMweb");
            node.setProtocolType(DicomNode.ProtocolType.DICOMWEB);
            node.setDicomWebBaseUrl("http://127.0.0.1:" + port + "/dicom-web");
            node.setAuthType("BEARER");
            node.setAuthSecret("secret-token-xyz");

            DicomWebClient client = DicomWebClient.getInstance();
            assertTrue(client.verify(node));
            assertEquals("Bearer secret-token-xyz", receivedAuth.get());

            Attributes keys = new Attributes();
            keys.setString(Tag.PatientName, VR.PN, "Tama*");
            List<Attributes> found = client.qidoSearchStudies(node, keys);
            assertEquals(1, found.size());
            assertEquals("Tama^Cat", found.get(0).getString(Tag.PatientName));

            List<File> retrieved = client.wadoRetrieveStudy(node, "1.2.840.10008.99.1", tempDir);
            assertEquals(1, retrieved.size());
            assertArrayEquals(sampleDicom, Files.readAllBytes(retrieved.get(0).toPath()));

            Path stowFile = tempDir.resolve("upload.dcm");
            Files.write(stowFile, sampleDicom);
            DicomWebClient.StowResult stowResult = client.stowStore(node, Collections.singletonList(stowFile.toFile()));
            assertEquals(1, stowResult.sentFiles);
            assertArrayEquals(sampleDicom, storedPayload.get());
        } finally {
            mockServer.stop(0);
        }
    }

    @Test
    void webServerServiceExposesQidoAndGuardsStowWhenDisabled() throws Exception {
        WebServerService service = WebServerService.getInstance();
        boolean oldHttps = AppPreferences.getBool("webserver.httpsEnabled", false);
        boolean oldIdentifiedOnly = AppPreferences.getBool("webserver.wadoIdentifiedOnly", true);
        boolean oldAuth = AppPreferences.getBool("webserver.requireAuth", false);
        boolean oldWado = AppPreferences.isWADOEnabled();
        boolean oldStow = AppPreferences.isSTOWRSEnabled();
        service.stop();
        try {
            AppPreferences.setBool("webserver.httpsEnabled", false);
            AppPreferences.setBool("webserver.wadoIdentifiedOnly", false);
            AppPreferences.setBool("webserver.requireAuth", false);
            AppPreferences.setWADOEnabled(true);
            AppPreferences.setSTOWRSEnabled(false);

            int port = service.startForTest();

            HttpURLConnection qidoConn = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/dicom-web/studies").openConnection();
            qidoConn.setConnectTimeout(5000);
            qidoConn.setReadTimeout(5000);
            qidoConn.setRequestMethod("GET");
            assertEquals(200, qidoConn.getResponseCode());
            String qidoBody = new String(readAllBytes(qidoConn.getInputStream()), StandardCharsets.UTF_8);
            assertTrue(qidoBody.trim().startsWith("["));
            qidoConn.disconnect();

            HttpURLConnection stowConn = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/dicom-web/studies").openConnection();
            stowConn.setConnectTimeout(5000);
            stowConn.setReadTimeout(5000);
            stowConn.setRequestMethod("POST");
            stowConn.setDoOutput(true);
            try (OutputStream out = stowConn.getOutputStream()) {
                out.write(new byte[] { 1, 2, 3 });
            }
            assertEquals(403, stowConn.getResponseCode());
            stowConn.disconnect();
        } finally {
            service.stop();
            AppPreferences.setBool("webserver.httpsEnabled", oldHttps);
            AppPreferences.setBool("webserver.wadoIdentifiedOnly", oldIdentifiedOnly);
            AppPreferences.setBool("webserver.requireAuth", oldAuth);
            AppPreferences.setWADOEnabled(oldWado);
            AppPreferences.setSTOWRSEnabled(oldStow);
        }
    }

    @Test
    void buildStudiesUrlRejectsNonHttpSchemes() {
        DicomNode bad = new DicomNode();
        bad.setProtocolType(DicomNode.ProtocolType.DICOMWEB);
        bad.setDicomWebBaseUrl("ftp://invalid.example.com/dicom-web");
        assertThrows(IOException.class, () -> DicomWebClient.buildStudiesUrl(bad, null));
    }

    private static byte[] readAllBytes(InputStream is) throws IOException {
        try (InputStream in = is; ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }
}
