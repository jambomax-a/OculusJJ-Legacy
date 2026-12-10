package com.oculus.jj.model;

import com.oculus.jj.threads.ThreadsManager;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * DICOMweb (QIDO-RS / WADO-RS / STOW-RS) クライアント実装。
 * Java 8 互換の {@link HttpURLConnection} を使用し、HTTPS・Basic認証・Bearer Token認証に対応する。
 */
public final class DicomWebClient {
    private static final Logger logger = LoggerFactory.getLogger(DicomWebClient.class);
    private static final DicomWebClient INSTANCE = new DicomWebClient();
    private static final int STOW_BATCH_MAX_FILES = 32;
    private static final long STOW_BATCH_MAX_BYTES = 32L * 1024 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 20_000;
    private static final int READ_TIMEOUT_MS = 60_000;

    public static final class StowResult {
        public final int sentFiles;
        public final int statusCode;
        public final String responseBody;

        public StowResult(int sentFiles, int statusCode, String responseBody) {
            this.sentFiles = sentFiles;
            this.statusCode = statusCode;
            this.responseBody = responseBody;
        }
    }

    private static final class RawResponse {
        private final int statusCode;
        private final String contentType;
        private final byte[] body;

        private RawResponse(int statusCode, String contentType, byte[] body) {
            this.statusCode = statusCode;
            this.contentType = contentType;
            this.body = body;
        }

        private String bodyAsUtf8() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private DicomWebClient() {
    }

    public static DicomWebClient getInstance() {
        return INSTANCE;
    }

    public boolean verify(DicomNode node) throws IOException, InterruptedException {
        String url = buildStudiesUrl(node, node.getQidoPath()) + "?limit=1";
        RawResponse res = sendGet(url, node, "application/dicom+json, application/json");
        int status = res.statusCode;
        if (status == 200 || status == 204) {
            return true;
        }
        throw new IOException("DICOMweb verify failed (HTTP " + status + "): " + summarizeBody(res.bodyAsUtf8()));
    }

    public List<Attributes> qidoSearchStudies(DicomNode node, Attributes keys) throws IOException, InterruptedException {
        String baseUrl = buildStudiesUrl(node, node.getQidoPath());
        String query = buildQidoQueryString(keys);
        String url = query.isEmpty() ? baseUrl : baseUrl + "?" + query;

        RawResponse res = sendGet(url, node, "application/dicom+json, application/json");
        int status = res.statusCode;
        if (status == 204) {
            return Collections.emptyList();
        }
        if (status != 200) {
            throw new IOException("QIDO-RS studies query failed (HTTP " + status + "): " + summarizeBody(res.bodyAsUtf8()));
        }
        return DicomJsonUtils.fromJsonArray(res.bodyAsUtf8());
    }

    public List<Attributes> qidoSearchSeries(DicomNode node, String studyInstanceUID, Attributes keys)
            throws IOException, InterruptedException {
        if (isBlank(studyInstanceUID)) {
            throw new IOException("StudyInstanceUID is required for QIDO-RS series search.");
        }
        String baseUrl = buildStudiesUrl(node, node.getQidoPath()) + "/" + encodeSegment(studyInstanceUID.trim()) + "/series";
        String query = buildQidoQueryString(keys);
        String url = query.isEmpty() ? baseUrl : baseUrl + "?" + query;

        RawResponse res = sendGet(url, node, "application/dicom+json, application/json");
        int status = res.statusCode;
        if (status == 204) {
            return Collections.emptyList();
        }
        if (status != 200) {
            throw new IOException("QIDO-RS series query failed (HTTP " + status + "): " + summarizeBody(res.bodyAsUtf8()));
        }
        return DicomJsonUtils.fromJsonArray(res.bodyAsUtf8());
    }

    public DicomService.MoveResult wadoRetrieveStudyToIncoming(DicomNode node, String studyInstanceUID)
            throws IOException, InterruptedException {
        DicomDatabase db = DicomDatabase.activeLocalDatabase();
        if (db == null) {
            db = DicomDatabase.defaultDatabase();
        }
        if (db == null) {
            throw new IOException("Local DICOM database is not available.");
        }
        Path incomingDir = Paths.get(db.incomingDirPath());
        Files.createDirectories(incomingDir);

        List<File> saved = wadoRetrieveStudy(node, studyInstanceUID, incomingDir);
        return new DicomService.MoveResult(0, saved.size(), 0, 0, null);
    }

    public List<File> wadoRetrieveStudy(DicomNode node, String studyInstanceUID, Path targetDir)
            throws IOException, InterruptedException {
        if (isBlank(studyInstanceUID)) {
            throw new IOException("StudyInstanceUID is required for WADO-RS retrieve.");
        }
        String url = buildStudiesUrl(node, node.getWadoPath()) + "/" + encodeSegment(studyInstanceUID.trim());
        return executeWadoRetrieve(node, url, targetDir);
    }

    public List<File> wadoRetrieveSeries(DicomNode node, String studyInstanceUID, String seriesInstanceUID, Path targetDir)
            throws IOException, InterruptedException {
        if (isBlank(studyInstanceUID) || isBlank(seriesInstanceUID)) {
            throw new IOException("StudyInstanceUID and SeriesInstanceUID are required for WADO-RS retrieve.");
        }
        String url = buildStudiesUrl(node, node.getWadoPath()) + "/" + encodeSegment(studyInstanceUID.trim())
                + "/series/" + encodeSegment(seriesInstanceUID.trim());
        return executeWadoRetrieve(node, url, targetDir);
    }

    public byte[] wadoRetrieveInstanceBytes(DicomNode node, String studyUID, String seriesUID, String sopUID)
            throws IOException, InterruptedException {
        String url = buildStudiesUrl(node, node.getWadoPath()) + "/" + encodeSegment(studyUID.trim())
                + "/series/" + encodeSegment(seriesUID.trim())
                + "/instances/" + encodeSegment(sopUID.trim());
        RawResponse res = sendGet(url, node, "multipart/related; type=\"application/dicom\", application/dicom");
        if (res.statusCode != 200) {
            throw new IOException("WADO-RS instance retrieve failed (HTTP " + res.statusCode + ")");
        }
        String contentType = res.contentType != null ? res.contentType : "";
        if (contentType.toLowerCase(Locale.ROOT).contains("multipart/related")) {
            List<MultipartRelatedCodec.Part> parts = MultipartRelatedCodec.parseMultipartRelated(res.body, contentType);
            if (parts.isEmpty()) {
                throw new IOException("WADO-RS returned empty multipart response.");
            }
            return parts.get(0).getBody();
        }
        return res.body;
    }

    public String wadoRetrieveInstanceMetadata(DicomNode node, String studyUID, String seriesUID, String sopUID)
            throws IOException, InterruptedException {
        String url = buildStudiesUrl(node, node.getWadoPath()) + "/" + encodeSegment(studyUID.trim())
                + "/series/" + encodeSegment(seriesUID.trim())
                + "/instances/" + encodeSegment(sopUID.trim()) + "/metadata";
        RawResponse res = sendGet(url, node, "application/dicom+json, application/json");
        if (res.statusCode != 200) {
            throw new IOException("WADO-RS metadata request failed (HTTP " + res.statusCode + "): " + summarizeBody(res.bodyAsUtf8()));
        }
        return res.bodyAsUtf8();
    }

    public StowResult stowStore(DicomNode node, List<File> files) throws IOException, InterruptedException {
        if (files == null || files.isEmpty()) {
            throw new IOException("No DICOM files specified for STOW-RS.");
        }
        String url = buildStudiesUrl(node, node.getStowPath());

        int totalSent = 0;
        int lastStatus = 200;
        StringBuilder responseSummary = new StringBuilder();

        List<byte[]> batch = new ArrayList<>();
        long batchBytes = 0;
        for (File file : files) {
            if (file == null || !file.isFile()) {
                continue;
            }
            byte[] payload = Files.readAllBytes(file.toPath());
            if (!batch.isEmpty() && (batch.size() >= STOW_BATCH_MAX_FILES || batchBytes + payload.length > STOW_BATCH_MAX_BYTES)) {
                RawResponse res = sendStowBatch(node, url, batch);
                lastStatus = res.statusCode;
                totalSent += batch.size();
                String bodyText = res.bodyAsUtf8();
                if (!isBlank(bodyText)) {
                    responseSummary.append(bodyText).append('\n');
                }
                batch.clear();
                batchBytes = 0;
            }
            batch.add(payload);
            batchBytes += payload.length;
        }
        if (!batch.isEmpty()) {
            RawResponse res = sendStowBatch(node, url, batch);
            lastStatus = res.statusCode;
            totalSent += batch.size();
            String bodyText = res.bodyAsUtf8();
            if (!isBlank(bodyText)) {
                responseSummary.append(bodyText);
            }
        }
        return new StowResult(totalSent, lastStatus, responseSummary.toString().trim());
    }

    private RawResponse sendStowBatch(DicomNode node, String url, List<byte[]> payloads)
            throws IOException, InterruptedException {
        String boundary = MultipartRelatedCodec.generateBoundary();
        byte[] body = MultipartRelatedCodec.buildDicomMultipart(payloads, boundary);
        RawResponse res = sendPost(
                url,
                node,
                "multipart/related; type=\"application/dicom\"; boundary=" + boundary,
                "application/dicom+json, application/json",
                body);
        int status = res.statusCode;
        if (status != 200 && status != 202) {
            throw new IOException("STOW-RS failed (HTTP " + status + "): " + summarizeBody(res.bodyAsUtf8()));
        }
        return res;
    }

    private List<File> executeWadoRetrieve(DicomNode node, String url, Path targetDir)
            throws IOException, InterruptedException {
        Files.createDirectories(targetDir);
        ThreadsManager tm = ThreadsManager.defaultManager();
        Thread currentThread = Thread.currentThread();
        tm.setThreadStatus(currentThread, "Downloading via WADO-RS...");
        tm.setThreadProgress(currentThread, -1.0);

        RawResponse res = sendGet(url, node, "multipart/related; type=\"application/dicom\", application/dicom");
        int status = res.statusCode;
        if (status == 204) {
            return Collections.emptyList();
        }
        if (status != 200) {
            String errText = res.bodyAsUtf8();
            throw new IOException("WADO-RS retrieve failed (HTTP " + status + "): " + summarizeBody(errText));
        }

        String rawContentType = res.contentType != null ? res.contentType : "";
        String contentType = rawContentType.toLowerCase(Locale.ROOT);
        List<File> savedFiles = new ArrayList<>();
        if (contentType.contains("multipart/related")) {
            List<MultipartRelatedCodec.Part> parts = MultipartRelatedCodec.parseMultipartRelated(res.body, rawContentType);
            int total = parts.size();
            for (int i = 0; i < total; i++) {
                MultipartRelatedCodec.Part part = parts.get(i);
                if (part.getBody() == null || part.getBody().length == 0) {
                    continue;
                }
                Path outPath = targetDir.resolve("wado-" + UUID.randomUUID() + ".dcm");
                Files.write(outPath, part.getBody());
                savedFiles.add(outPath.toFile());
                if (total > 0) {
                    tm.setThreadProgress(currentThread, (double) (i + 1) / total);
                    tm.setThreadStatus(currentThread, String.format("WADO-RS received %d/%d", i + 1, total));
                }
            }
        } else if (res.body.length > 0) {
            Path outPath = targetDir.resolve("wado-" + UUID.randomUUID() + ".dcm");
            Files.write(outPath, res.body);
            savedFiles.add(outPath.toFile());
            tm.setThreadProgress(currentThread, 1.0);
        }
        logger.info("WADO-RS retrieved {} file(s) from {}", savedFiles.size(), url);
        return savedFiles;
    }

    private RawResponse sendGet(String url, DicomNode node, String accept) throws IOException {
        HttpURLConnection conn = openConnection(url, "GET", node);
        if (accept != null) {
            conn.setRequestProperty("Accept", accept);
        }
        return readResponse(conn);
    }

    private RawResponse sendPost(String url, DicomNode node, String contentType, String accept, byte[] body)
            throws IOException {
        HttpURLConnection conn = openConnection(url, "POST", node);
        if (contentType != null) {
            conn.setRequestProperty("Content-Type", contentType);
        }
        if (accept != null) {
            conn.setRequestProperty("Accept", accept);
        }
        conn.setDoOutput(true);
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body);
        }
        return readResponse(conn);
    }

    private HttpURLConnection openConnection(String url, String method, DicomNode node) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestMethod(method);
        applyAuthHeaders(conn, node);
        return conn;
    }

    private static RawResponse readResponse(HttpURLConnection conn) throws IOException {
        try {
            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (stream == null && status >= 400) {
                stream = conn.getInputStream();
            }
            byte[] body = stream != null ? readAllBytes(stream) : new byte[0];
            String contentType = conn.getHeaderField("Content-Type");
            return new RawResponse(status, contentType, body);
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAllBytes(InputStream is) throws IOException {
        try (InputStream in = is; ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }

    static String buildStudiesUrl(DicomNode node, String customPath) throws IOException {
        if (node == null) {
            throw new IOException("DICOMweb node is null.");
        }
        String baseUrl = node.effectiveDicomWebBaseUrl();
        if (baseUrl.isEmpty()) {
            throw new IOException("DICOMweb Base URL is not configured for node: " + node.getName());
        }
        String lower = baseUrl.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new IOException("DICOMweb Base URL must start with http:// or https:// : " + baseUrl);
        }
        String normalizedBase = stripTrailingSlashes(baseUrl);
        String suffix = !isBlank(customPath) ? customPath.trim() : "/studies";
        if (!suffix.startsWith("/")) {
            suffix = "/" + suffix;
        }
        suffix = stripTrailingSlashes(suffix);
        return normalizedBase + suffix;
    }

    static String buildQidoQueryString(Attributes keys) {
        Map<String, String> params = new LinkedHashMap<>();
        if (keys != null) {
            addParamIfMeaningful(params, "PatientName", keys.getString(Tag.PatientName));
            addParamIfMeaningful(params, "PatientID", keys.getString(Tag.PatientID));
            addParamIfMeaningful(params, "StudyDate", keys.getString(Tag.StudyDate));
            addParamIfMeaningful(params, "ModalitiesInStudy", keys.getString(Tag.ModalitiesInStudy));
            addParamIfMeaningful(params, "Modality", keys.getString(Tag.Modality));
            addParamIfMeaningful(params, "StudyDescription", keys.getString(Tag.StudyDescription));
            addParamIfMeaningful(params, "AccessionNumber", keys.getString(Tag.AccessionNumber));
            addParamIfMeaningful(params, "StudyInstanceUID", keys.getString(Tag.StudyInstanceUID));
            addParamIfMeaningful(params, "SeriesInstanceUID", keys.getString(Tag.SeriesInstanceUID));
            addParamIfMeaningful(params, "SOPInstanceUID", keys.getString(Tag.SOPInstanceUID));
        }
        params.put("includefield", "all");

        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(urlEncodeUtf8(entry.getKey()))
                    .append('=')
                    .append(urlEncodeUtf8(entry.getValue()));
        }
        return sb.toString();
    }

    private static void addParamIfMeaningful(Map<String, String> params, String key, String value) {
        if (value == null) {
            return;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || "*".equals(trimmed)) {
            return;
        }
        params.put(key, trimmed);
    }

    static void applyAuthHeaders(HttpURLConnection conn, DicomNode node) {
        if (node == null) {
            return;
        }
        String authType = node.getAuthType().toUpperCase(Locale.ROOT);
        String secret = node.resolveAuthSecret();
        if ("BASIC".equals(authType)) {
            String user = node.getUsername() != null ? node.getUsername() : "";
            String token = Base64.getEncoder().encodeToString((user + ":" + secret).getBytes(StandardCharsets.UTF_8));
            conn.setRequestProperty("Authorization", "Basic " + token);
        } else if ("BEARER".equals(authType) && !secret.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + secret);
        }
    }

    private static String stripTrailingSlashes(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '/') {
            end--;
        }
        return s.substring(0, end);
    }

    private static String encodeSegment(String segment) {
        return urlEncodeUtf8(segment).replace("+", "%20");
    }

    private static String urlEncodeUtf8(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException ex) {
            throw new IllegalStateException("UTF-8 encoding is unavailable", ex);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String summarizeBody(String body) {
        if (isBlank(body)) {
            return "(empty)";
        }
        String singleLine = body.replaceAll("\\s+", " ").trim();
        return singleLine.length() > 240 ? singleLine.substring(0, 240) + "..." : singleLine;
    }
}
