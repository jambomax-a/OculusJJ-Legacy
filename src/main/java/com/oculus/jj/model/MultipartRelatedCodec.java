package com.oculus.jj.model;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * DICOMweb (PS3.18) の {@code multipart/related} メッセージをエンコード・デコードするコーデック。
 * バイナリペイロードを破壊しないようバイト配列上で直接境界スキャンを行う。
 */
public final class MultipartRelatedCodec {

    public static final class Part {
        private final Map<String, String> headers;
        private final byte[] body;

        public Part(Map<String, String> headers, byte[] body) {
            this.headers = headers;
            this.body = body;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }

        public String getHeader(String name) {
            if (name == null) {
                return null;
            }
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        public String getContentType() {
            return getHeader("content-type");
        }

        public byte[] getBody() {
            return body;
        }
    }

    private MultipartRelatedCodec() {
    }

    public static String generateBoundary() {
        return "OculusJJBoundary-" + UUID.randomUUID().toString().replace("-", "");
    }

    public static byte[] buildDicomMultipart(List<byte[]> dicomPayloads, String boundary) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] boundaryBytes = ("--" + boundary).getBytes(StandardCharsets.US_ASCII);
        byte[] crlf = "\r\n".getBytes(StandardCharsets.US_ASCII);
        byte[] partHeader = "Content-Type: application/dicom\r\n\r\n".getBytes(StandardCharsets.US_ASCII);

        if (dicomPayloads != null) {
            for (byte[] payload : dicomPayloads) {
                if (payload == null) {
                    continue;
                }
                out.write(boundaryBytes);
                out.write(crlf);
                out.write(partHeader);
                out.write(payload);
                out.write(crlf);
            }
        }
        out.write(boundaryBytes);
        out.write("--\r\n".getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    public static String extractBoundary(String contentType) {
        if (contentType == null) {
            return null;
        }
        String[] segments = contentType.split(";");
        for (String seg : segments) {
            String trimmed = seg.trim();
            int eq = trimmed.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = trimmed.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            if ("boundary".equals(key)) {
                String val = trimmed.substring(eq + 1).trim();
                if (val.length() >= 2 && val.startsWith("\"") && val.endsWith("\"")) {
                    val = val.substring(1, val.length() - 1);
                }
                return val;
            }
        }
        return null;
    }

    public static List<Part> parseMultipartRelated(byte[] data, String contentType) throws IOException {
        if (data == null || data.length == 0) {
            return java.util.Collections.emptyList();
        }
        String boundary = extractBoundary(contentType);
        if (boundary == null || boundary.trim().isEmpty()) {
            throw new IOException("Missing multipart boundary in Content-Type: " + contentType);
        }
        return parseMultipartWithBoundary(data, boundary);
    }

    public static List<Part> parseMultipartWithBoundary(byte[] data, String boundary) {
        List<Part> parts = new ArrayList<>();
        if (data == null || data.length == 0 || boundary == null || boundary.isEmpty()) {
            return parts;
        }

        byte[] delim = ("--" + boundary).getBytes(StandardCharsets.US_ASCII);
        int pos = indexOf(data, delim, 0);
        while (pos >= 0) {
            int afterDelim = pos + delim.length;
            if (afterDelim + 1 < data.length && data[afterDelim] == '-' && data[afterDelim + 1] == '-') {
                // 終端境界 --boundary--
                break;
            }
            // 境界直後の改行をスキップ
            int headerStart = skipLineBreak(data, afterDelim);
            if (headerStart < 0) {
                break;
            }
            // 次の境界を検索
            int nextDelim = indexOf(data, delim, headerStart);
            if (nextDelim < 0) {
                break;
            }
            // ヘッダ終端 (\r\n\r\n または \n\n) を検索
            HeaderSplit split = findHeaderEnd(data, headerStart, nextDelim);
            Map<String, String> headers = new LinkedHashMap<>();
            int bodyStart;
            if (split != null) {
                String headerText = new String(data, headerStart, split.headerEnd - headerStart, StandardCharsets.UTF_8);
                parseHeaders(headerText, headers);
                bodyStart = split.bodyStart;
            } else {
                bodyStart = headerStart;
            }
            int bodyEnd = trimTrailingCrlf(data, bodyStart, nextDelim);
            byte[] body = Arrays.copyOfRange(data, bodyStart, bodyEnd);
            parts.add(new Part(headers, body));
            pos = nextDelim;
        }
        return parts;
    }

    private static void parseHeaders(String headerText, Map<String, String> headers) {
        for (String line : headerText.split("\\r?\\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                headers.put(name, value);
            }
        }
    }

    private static int skipLineBreak(byte[] data, int index) {
        if (index >= data.length) {
            return -1;
        }
        if (index + 1 < data.length && data[index] == '\r' && data[index + 1] == '\n') {
            return index + 2;
        }
        if (data[index] == '\n') {
            return index + 1;
        }
        return index;
    }

    private static int trimTrailingCrlf(byte[] data, int start, int end) {
        if (end - 2 >= start && data[end - 2] == '\r' && data[end - 1] == '\n') {
            return end - 2;
        }
        if (end - 1 >= start && data[end - 1] == '\n') {
            return end - 1;
        }
        return end;
    }

    private static HeaderSplit findHeaderEnd(byte[] data, int start, int limit) {
        for (int i = start; i < limit; i++) {
            if (i + 3 < limit && data[i] == '\r' && data[i + 1] == '\n'
                    && data[i + 2] == '\r' && data[i + 3] == '\n') {
                return new HeaderSplit(i, i + 4);
            }
            if (i + 1 < limit && data[i] == '\n' && data[i + 1] == '\n') {
                return new HeaderSplit(i, i + 2);
            }
        }
        return null;
    }

    private static int indexOf(byte[] haystack, byte[] needle, int fromIndex) {
        outer:
        for (int i = Math.max(0, fromIndex); i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static final class HeaderSplit {
        private final int headerEnd;
        private final int bodyStart;

        private HeaderSplit(int headerEnd, int bodyStart) {
            this.headerEnd = headerEnd;
            this.bodyStart = bodyStart;
        }

        private int headerEnd() { return headerEnd; }
        private int bodyStart() { return bodyStart; }
    }
}
