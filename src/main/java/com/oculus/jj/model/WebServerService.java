package com.oculus.jj.model;

import com.oculus.jj.config.AppPreferences;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Sequence;
import org.dcm4che3.data.Tag;
import org.dcm4che3.data.VR;
import org.dcm4che3.io.DicomInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 内蔵 HTTP サービス（WADO-URI {@code /wado} および DICOMweb {@code /dicom-web} QIDO-RS / WADO-RS / STOW-RS）。
 */
public final class WebServerService {
    private static final Logger logger = LoggerFactory.getLogger(WebServerService.class);
    private static final WebServerService INSTANCE = new WebServerService();
    private static final DateTimeFormatter DICOM_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private HttpServer server;
    private ExecutorService executor;

    private WebServerService() {
    }

    public static WebServerService getInstance() {
        return INSTANCE;
    }

    public synchronized boolean isRunning() {
        return server != null;
    }

    public synchronized void start() throws IOException {
        startAt(new InetSocketAddress(AppPreferences.getWebServerPort()));
    }

    synchronized int startForTest() throws IOException {
        startAt(new InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0));
        return server.getAddress().getPort();
    }

    private void startAt(InetSocketAddress address) throws IOException {
        if (server != null) {
            return;
        }
        if (AppPreferences.getBool("webserver.httpsEnabled", false)) {
            throw new IOException("HTTPS is enabled but no TLS listener is configured.");
        }
        HttpServer next = HttpServer.create(address, 0);
        next.createContext("/wado", this::handleWado);
        next.createContext("/dicom-web", this::handleDicomWeb);
        ExecutorService nextExecutor = Executors.newCachedThreadPool(r -> {
            Thread thread = new Thread(r, "OculusJJ-WADO");
            thread.setDaemon(true);
            return thread;
        });
        next.setExecutor(nextExecutor);
        next.start();
        server = next;
        executor = nextExecutor;
        logger.info("Web/DICOMweb server started on {}", address);
    }

    public synchronized void stop() {
        if (server != null) {
            server.stop(1);
            server = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private boolean rejectIfAuthRequired(HttpExchange exchange) throws IOException {
        if (AppPreferences.getBool("webserver.wadoIdentifiedOnly", true)
                || AppPreferences.getBool("webserver.requireAuth", false)) {
            exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"OculusJJ WADO\"");
            sendError(exchange, 401, "WADO authentication is enabled but user authentication is not configured.");
            return true;
        }
        return false;
    }

    private void handleWado(HttpExchange exchange) throws IOException {
        try {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendError(exchange, 405, "Only GET is supported.");
                return;
            }
            if (!AppPreferences.isWADOEnabled()) {
                sendError(exchange, 404, "WADO is disabled.");
                return;
            }
            if (rejectIfAuthRequired(exchange)) {
                return;
            }

            Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
            if (!"WADO".equalsIgnoreCase(query.getOrDefault("RequestType", ""))) {
                sendError(exchange, 400, "RequestType=WADO is required.");
                return;
            }
            String studyUID = query.get("StudyUID");
            String seriesUID = query.get("SeriesUID");
            String sopUID = query.get("SOPInstanceUID");
            if (blank(studyUID) || blank(seriesUID) || blank(sopUID)) {
                sendError(exchange, 400, "StudyUID, SeriesUID, and SOPInstanceUID are required.");
                return;
            }

            DicomDatabase database = resolveDatabase();
            DicomImage image = database == null ? null : database.findImageByUIDs(studyUID, seriesUID, sopUID);
            if (image == null || blank(image.completePath())) {
                sendError(exchange, 404, "DICOM instance not found.");
                return;
            }
            Path path = java.nio.file.Paths.get(image.completePath());
            if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
                sendError(exchange, 404, "DICOM instance is not available locally.");
                return;
            }

            Headers headers = exchange.getResponseHeaders();
            headers.set("Content-Type", "application/dicom");
            headers.set("Content-Disposition",
                    "inline; filename=\"" + path.getFileName().toString().replace("\"", "") + "\"");
            exchange.sendResponseHeaders(200, Files.size(path));
            try (OutputStream out = exchange.getResponseBody()) {
                Files.copy(path, out);
            }
        } catch (IllegalArgumentException ex) {
            sendError(exchange, 400, "Malformed WADO request.");
        } catch (Exception ex) {
            logger.warn("WADO request failed", ex);
            sendError(exchange, 500, "WADO request failed.");
        } finally {
            exchange.close();
        }
    }

    private void handleDicomWeb(HttpExchange exchange) throws IOException {
        try {
            if (!AppPreferences.isWADOEnabled() && !AppPreferences.isSTOWRSEnabled()) {
                sendError(exchange, 404, "DICOMweb is disabled.");
                return;
            }
            if (rejectIfAuthRequired(exchange)) {
                return;
            }

            String path = exchange.getRequestURI().getPath();
            String subPath = path != null && path.startsWith("/dicom-web")
                    ? path.substring("/dicom-web".length())
                    : "";
            List<String> segments = splitPathSegments(subPath);
            String method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);

            if ("POST".equals(method)) {
                handleStowRs(exchange, segments);
                return;
            }
            if (!"GET".equals(method)) {
                sendError(exchange, 405, "Method not supported.");
                return;
            }

            if (!AppPreferences.isWADOEnabled()) {
                sendError(exchange, 404, "WADO/QIDO is disabled.");
                return;
            }

            // /studies
            if (segments.size() == 1 && "studies".equals(segments.get(0))) {
                handleQidoStudies(exchange);
                return;
            }
            // /studies/{studyUID}
            if (segments.size() == 2 && "studies".equals(segments.get(0))) {
                handleWadoStudy(exchange, segments.get(1));
                return;
            }
            // /studies/{studyUID}/series
            if (segments.size() == 3 && "studies".equals(segments.get(0)) && "series".equals(segments.get(2))) {
                handleQidoSeries(exchange, segments.get(1));
                return;
            }
            // /studies/{studyUID}/series/{seriesUID}
            if (segments.size() == 4 && "studies".equals(segments.get(0)) && "series".equals(segments.get(2))) {
                handleWadoSeries(exchange, segments.get(1), segments.get(3));
                return;
            }
            // /studies/{studyUID}/series/{seriesUID}/instances
            if (segments.size() == 5 && "studies".equals(segments.get(0))
                    && "series".equals(segments.get(2)) && "instances".equals(segments.get(4))) {
                handleQidoInstances(exchange, segments.get(1), segments.get(3));
                return;
            }
            // /studies/{studyUID}/series/{seriesUID}/instances/{sopUID}
            if (segments.size() == 6 && "studies".equals(segments.get(0))
                    && "series".equals(segments.get(2)) && "instances".equals(segments.get(4))) {
                handleWadoInstance(exchange, segments.get(1), segments.get(3), segments.get(5));
                return;
            }
            // /studies/{studyUID}/series/{seriesUID}/instances/{sopUID}/metadata
            if (segments.size() == 7 && "studies".equals(segments.get(0))
                    && "series".equals(segments.get(2)) && "instances".equals(segments.get(4))
                    && "metadata".equals(segments.get(6))) {
                handleWadoInstanceMetadata(exchange, segments.get(1), segments.get(3), segments.get(5));
                return;
            }

            sendError(exchange, 404, "Unknown DICOMweb endpoint.");
        } catch (IllegalArgumentException ex) {
            sendError(exchange, 400, "Malformed DICOMweb request.");
        } catch (Exception ex) {
            logger.warn("DICOMweb request failed", ex);
            sendError(exchange, 500, "DICOMweb request failed: " + ex.getMessage());
        } finally {
            exchange.close();
        }
    }

    private void handleQidoStudies(HttpExchange exchange) throws IOException {
        DicomDatabase db = resolveDatabase();
        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
        List<Attributes> matches = new ArrayList<>();
        if (db != null) {
            int offset = parseIntOrDefault(query.get("offset"), 0);
            int limit = parseIntOrDefault(query.get("limit"), Integer.MAX_VALUE);
            int matchedIndex = 0;
            for (DicomStudy study : db.getStudies()) {
                if (study == null || study.isDistant()) {
                    continue;
                }
                if (!matchesStudyQuery(study, query)) {
                    continue;
                }
                if (matchedIndex++ < offset) {
                    continue;
                }
                matches.add(studyToAttributes(study));
                if (matches.size() >= limit) {
                    break;
                }
            }
        }
        sendJsonResponse(exchange, 200, "application/dicom+json; charset=UTF-8", DicomJsonUtils.toJsonArray(matches));
    }

    private void handleQidoSeries(HttpExchange exchange, String studyUID) throws IOException {
        DicomDatabase db = resolveDatabase();
        DicomStudy study = db != null ? db.getStudyByUID(studyUID) : null;
        if (study == null || study.isDistant()) {
            sendError(exchange, 404, "Study not found.");
            return;
        }
        List<Attributes> list = new ArrayList<>();
        Set<DicomSeries> seriesSet = study.getSeries();
        if (seriesSet != null) {
            for (DicomSeries series : seriesSet) {
                if (series != null) {
                    list.add(seriesToAttributes(study, series));
                }
            }
        }
        sendJsonResponse(exchange, 200, "application/dicom+json; charset=UTF-8", DicomJsonUtils.toJsonArray(list));
    }

    private void handleQidoInstances(HttpExchange exchange, String studyUID, String seriesUID) throws IOException {
        DicomDatabase db = resolveDatabase();
        DicomStudy study = db != null ? db.getStudyByUID(studyUID) : null;
        if (study == null || study.isDistant()) {
            sendError(exchange, 404, "Study not found.");
            return;
        }
        DicomSeries series = study.getSeriesByUID(seriesUID);
        if (series == null) {
            sendError(exchange, 404, "Series not found.");
            return;
        }
        db.loadImagesForSeriesIfNeeded(series);
        List<Attributes> list = new ArrayList<>();
        if (series.getImages() != null) {
            for (DicomImage image : series.getImages()) {
                if (image != null) {
                    list.add(imageToAttributes(study, series, image));
                }
            }
        }
        sendJsonResponse(exchange, 200, "application/dicom+json; charset=UTF-8", DicomJsonUtils.toJsonArray(list));
    }

    private void handleWadoStudy(HttpExchange exchange, String studyUID) throws IOException {
        DicomDatabase db = resolveDatabase();
        DicomStudy study = db != null ? db.getStudyByUID(studyUID) : null;
        if (study == null || study.isDistant()) {
            sendError(exchange, 404, "Study not found.");
            return;
        }
        List<byte[]> payloads = new ArrayList<>();
        if (study.getSeries() != null) {
            for (DicomSeries series : study.getSeries()) {
                collectSeriesPayloads(db, series, payloads);
            }
        }
        if (payloads.isEmpty()) {
            sendError(exchange, 404, "No local DICOM instances found for study.");
            return;
        }
        sendMultipartDicom(exchange, payloads);
    }

    private void handleWadoSeries(HttpExchange exchange, String studyUID, String seriesUID) throws IOException {
        DicomDatabase db = resolveDatabase();
        DicomStudy study = db != null ? db.getStudyByUID(studyUID) : null;
        DicomSeries series = study != null && !study.isDistant() ? study.getSeriesByUID(seriesUID) : null;
        if (series == null) {
            sendError(exchange, 404, "Series not found.");
            return;
        }
        List<byte[]> payloads = new ArrayList<>();
        collectSeriesPayloads(db, series, payloads);
        if (payloads.isEmpty()) {
            sendError(exchange, 404, "No local DICOM instances found for series.");
            return;
        }
        sendMultipartDicom(exchange, payloads);
    }

    private void handleWadoInstance(HttpExchange exchange, String studyUID, String seriesUID, String sopUID)
            throws IOException {
        DicomDatabase db = resolveDatabase();
        DicomImage image = db != null ? db.findImageByUIDs(studyUID, seriesUID, sopUID) : null;
        if (image == null || blank(image.completePath())) {
            sendError(exchange, 404, "DICOM instance not found.");
            return;
        }
        Path path = java.nio.file.Paths.get(image.completePath());
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            sendError(exchange, 404, "DICOM instance is not available locally.");
            return;
        }
        String accept = exchange.getRequestHeaders().getFirst("Accept");
        if (accept != null && accept.toLowerCase(Locale.ROOT).contains("multipart/related")) {
            sendMultipartDicom(exchange, java.util.Collections.singletonList(Files.readAllBytes(path)));
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "application/dicom");
        exchange.sendResponseHeaders(200, Files.size(path));
        try (OutputStream out = exchange.getResponseBody()) {
            Files.copy(path, out);
        }
    }

    private void handleWadoInstanceMetadata(HttpExchange exchange, String studyUID, String seriesUID, String sopUID)
            throws IOException {
        DicomDatabase db = resolveDatabase();
        DicomImage image = db != null ? db.findImageByUIDs(studyUID, seriesUID, sopUID) : null;
        if (image == null || blank(image.completePath())) {
            sendError(exchange, 404, "DICOM instance not found.");
            return;
        }
        Path path = java.nio.file.Paths.get(image.completePath());
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            sendError(exchange, 404, "DICOM instance is not available locally.");
            return;
        }
        Attributes attrs;
        try (DicomInputStream dis = new DicomInputStream(path.toFile())) {
            attrs = dis.readDataset();
        }
        sendJsonResponse(exchange, 200, "application/dicom+json; charset=UTF-8",
                DicomJsonUtils.toJsonArray(java.util.Collections.singletonList(attrs)));
    }

    private void handleStowRs(HttpExchange exchange, List<String> segments) throws IOException {
        if (!AppPreferences.isSTOWRSEnabled()) {
            sendError(exchange, 403, "STOW-RS is disabled.");
            return;
        }
        if (!(segments.size() == 1 || segments.size() == 2) || !"studies".equals(segments.get(0))) {
            sendError(exchange, 404, "STOW-RS accepts POST /dicom-web/studies or /dicom-web/studies/{studyUID}.");
            return;
        }
        DicomDatabase db = resolveDatabase();
        if (db == null) {
            sendError(exchange, 500, "Local DICOM database is not available.");
            return;
        }

        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        byte[] body = readStreamBytes(exchange.getRequestBody());
        if (body.length == 0) {
            sendError(exchange, 400, "Empty STOW-RS request body.");
            return;
        }

        List<byte[]> dicomPayloads = new ArrayList<>();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).contains("multipart/related")) {
            for (MultipartRelatedCodec.Part part : MultipartRelatedCodec.parseMultipartRelated(body, contentType)) {
                if (part.getBody() != null && part.getBody().length > 0) {
                    dicomPayloads.add(part.getBody());
                }
            }
        } else {
            dicomPayloads.add(body);
        }
        if (dicomPayloads.isEmpty()) {
            sendError(exchange, 400, "No DICOM payloads found in STOW-RS request.");
            return;
        }

        Path incomingDir = java.nio.file.Paths.get(db.incomingDirPath());
        Files.createDirectories(incomingDir);

        Attributes responseAttrs = new Attributes();
        Sequence refSeq = responseAttrs.newSequence(Tag.ReferencedSOPSequence, dicomPayloads.size());
        for (byte[] payload : dicomPayloads) {
            Path target = incomingDir.resolve("stow-" + UUID.randomUUID() + ".dcm");
            Files.write(target, payload);
            try (DicomInputStream dis = new DicomInputStream(target.toFile())) {
                Attributes ds = dis.readDataset();
                Attributes item = new Attributes();
                String sopClass = ds.getString(Tag.SOPClassUID);
                String sopInst = ds.getString(Tag.SOPInstanceUID);
                if (sopClass != null) {
                    item.setString(Tag.ReferencedSOPClassUID, VR.UI, sopClass);
                }
                if (sopInst != null) {
                    item.setString(Tag.ReferencedSOPInstanceUID, VR.UI, sopInst);
                }
                refSeq.add(item);
            } catch (Exception ignored) {
            }
        }
        db.importFilesFromIncomingDir(false, 0);

        sendJsonResponse(exchange, 200, "application/dicom+json; charset=UTF-8",
                DicomJsonUtils.toJsonObject(responseAttrs));
    }

    private static void collectSeriesPayloads(DicomDatabase db, DicomSeries series, List<byte[]> out)
            throws IOException {
        if (series == null) {
            return;
        }
        db.loadImagesForSeriesIfNeeded(series);
        if (series.getImages() == null) {
            return;
        }
        for (DicomImage img : series.getImages()) {
            if (img == null || blank(img.completePath())) {
                continue;
            }
            Path p = java.nio.file.Paths.get(img.completePath());
            if (Files.isRegularFile(p) && Files.isReadable(p)) {
                out.add(Files.readAllBytes(p));
            }
        }
    }

    private static void sendMultipartDicom(HttpExchange exchange, List<byte[]> payloads) throws IOException {
        String boundary = MultipartRelatedCodec.generateBoundary();
        byte[] body = MultipartRelatedCodec.buildDicomMultipart(payloads, boundary);
        exchange.getResponseHeaders().set("Content-Type",
                "multipart/related; type=\"application/dicom\"; boundary=" + boundary);
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static void sendJsonResponse(HttpExchange exchange, int status, String contentType, String json)
            throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static boolean matchesStudyQuery(DicomStudy study, Map<String, String> query) {
        if (!matchesFilter(study.getPatientName(), query.get("PatientName"))) return false;
        if (!matchesFilter(study.getPatientID(), query.get("PatientID"))) return false;
        if (!matchesFilter(study.getModality(), query.get("ModalitiesInStudy"))) return false;
        if (!matchesFilter(study.getStudyName(), query.get("StudyDescription"))) return false;
        if (!matchesFilter(study.getAccessionNumber(), query.get("AccessionNumber"))) return false;
        if (!matchesFilter(study.getStudyInstanceUID(), query.get("StudyInstanceUID"))) return false;
        String studyDateQuery = query.get("StudyDate");
        if (!blank(studyDateQuery) && !"*".equals(studyDateQuery.trim())) {
            String dateStr = study.getDate() != null ? DICOM_DATE.format(study.getDate()) : "";
            if (!matchesFilter(dateStr, studyDateQuery)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesFilter(String actual, String filter) {
        if (blank(filter) || "*".equals(filter.trim())) {
            return true;
        }
        if (actual == null) {
            return false;
        }
        String normActual = actual.toLowerCase(Locale.ROOT);
        String normFilter = filter.trim().toLowerCase(Locale.ROOT).replace("*", "");
        if (normFilter.isEmpty()) {
            return true;
        }
        return normActual.contains(normFilter);
    }

    private static Attributes studyToAttributes(DicomStudy study) {
        Attributes attrs = new Attributes();
        setIfNotBlank(attrs, Tag.StudyInstanceUID, VR.UI, study.getStudyInstanceUID());
        setIfNotBlank(attrs, Tag.PatientName, VR.PN, study.getPatientName());
        setIfNotBlank(attrs, Tag.PatientID, VR.LO, study.getPatientID());
        setIfNotBlank(attrs, Tag.PatientSex, VR.CS, study.getPatientSex());
        setIfNotBlank(attrs, Tag.ModalitiesInStudy, VR.CS, study.getModality());
        setIfNotBlank(attrs, Tag.StudyDescription, VR.LO, study.getStudyName());
        setIfNotBlank(attrs, Tag.AccessionNumber, VR.SH, study.getAccessionNumber());
        setIfNotBlank(attrs, Tag.StudyID, VR.SH, study.getStudyID());
        if (study.getDate() != null) {
            attrs.setString(Tag.StudyDate, VR.DA, DICOM_DATE.format(study.getDate()));
        }
        if (study.getNumberOfImages() != null) {
            attrs.setInt(Tag.NumberOfStudyRelatedInstances, VR.IS, study.getNumberOfImages());
        }
        if (study.getSeries() != null) {
            attrs.setInt(Tag.NumberOfStudyRelatedSeries, VR.IS, study.getSeries().size());
        }
        return attrs;
    }

    private static Attributes seriesToAttributes(DicomStudy study, DicomSeries series) {
        Attributes attrs = new Attributes();
        setIfNotBlank(attrs, Tag.StudyInstanceUID, VR.UI, study.getStudyInstanceUID());
        String seriesUid = !blank(series.getSeriesInstanceUID()) ? series.getSeriesInstanceUID() : series.getSeriesDICOMUID();
        setIfNotBlank(attrs, Tag.SeriesInstanceUID, VR.UI, seriesUid);
        setIfNotBlank(attrs, Tag.Modality, VR.CS, series.getModality());
        setIfNotBlank(attrs, Tag.SeriesDescription, VR.LO, series.getSeriesDescription());
        if (series.getSeriesNumber() != null) {
            attrs.setInt(Tag.SeriesNumber, VR.IS, series.getSeriesNumber());
        }
        if (series.getNumberOfImages() != null) {
            attrs.setInt(Tag.NumberOfSeriesRelatedInstances, VR.IS, series.getNumberOfImages());
        }
        return attrs;
    }

    private static Attributes imageToAttributes(DicomStudy study, DicomSeries series, DicomImage image) {
        Attributes attrs = new Attributes();
        setIfNotBlank(attrs, Tag.StudyInstanceUID, VR.UI, study.getStudyInstanceUID());
        String seriesUid = !blank(series.getSeriesInstanceUID()) ? series.getSeriesInstanceUID() : series.getSeriesDICOMUID();
        setIfNotBlank(attrs, Tag.SeriesInstanceUID, VR.UI, seriesUid);
        setIfNotBlank(attrs, Tag.SOPInstanceUID, VR.UI, image.getSopInstanceUID());
        setIfNotBlank(attrs, Tag.SOPClassUID, VR.UI, image.getSopClassUID());
        if (image.getInstanceNumber() != null) {
            attrs.setInt(Tag.InstanceNumber, VR.IS, image.getInstanceNumber());
        }
        return attrs;
    }

    private static void setIfNotBlank(Attributes attrs, int tag, VR vr, String value) {
        if (!blank(value)) {
            attrs.setString(tag, vr, value);
        }
    }

    private static DicomDatabase resolveDatabase() {
        DicomDatabase database = DicomDatabase.activeLocalDatabase();
        return database != null ? database : DicomDatabase.defaultDatabase();
    }

    private static List<String> splitPathSegments(String subPath) throws java.io.UnsupportedEncodingException {
        List<String> segments = new ArrayList<>();
        if (blank(subPath)) {
            return segments;
        }
        String utf8 = StandardCharsets.UTF_8.name();
        for (String raw : subPath.split("/")) {
            if (!raw.isEmpty()) {
                segments.add(URLDecoder.decode(raw, utf8));
            }
        }
        return segments;
    }

    private static byte[] readStreamBytes(java.io.InputStream is) throws IOException {
        try (java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }

    private static int parseIntOrDefault(String s, int fallback) {
        if (blank(s)) {
            return fallback;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static Map<String, String> parseQuery(String rawQuery) throws java.io.UnsupportedEncodingException {
        Map<String, String> values = new HashMap<>();
        if (blank(rawQuery)) {
            return values;
        }
        for (String part : rawQuery.split("&")) {
            int separator = part.indexOf('=');
            String key = separator < 0 ? part : part.substring(0, separator);
            String value = separator < 0 ? "" : part.substring(separator + 1);
            String utf8 = StandardCharsets.UTF_8.name();
            values.put(URLDecoder.decode(key, utf8), URLDecoder.decode(value, utf8));
        }
        return values;
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static void sendError(HttpExchange exchange, int status, String message) throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
