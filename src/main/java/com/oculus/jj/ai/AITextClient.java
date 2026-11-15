package com.oculus.jj.ai;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Sends user-provided text to a local Ollama or OpenAI-compatible endpoint. */
public final class AITextClient {
    public enum Provider {
        OLLAMA,
        OPENAI_COMPATIBLE
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 180_000;

    private AITextClient() {
    }

    public static String generate(Provider provider, String baseUrl, String model, String apiKey, String prompt)
            throws IOException, InterruptedException {
        if (provider == null || isBlank(model) || isBlank(prompt)) {
            throw new IllegalArgumentException("Provider, model, and prompt are required.");
        }

        URI endpoint = endpoint(provider, baseUrl);
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("model", model.trim());
        if (provider == Provider.OLLAMA) {
            payload.put("stream", false);
        }
        ArrayNode messages = payload.putArray("messages");
        messages.addObject().put("role", "user").put("content", prompt);

        byte[] requestBytes = MAPPER.writeValueAsBytes(payload);
        HttpURLConnection conn = (HttpURLConnection) endpoint.toURL().openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        if (provider == Provider.OPENAI_COMPATIBLE && !isBlank(apiKey)) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        }

        try {
            try (OutputStream out = conn.getOutputStream()) {
                out.write(requestBytes);
            }
            int statusCode = conn.getResponseCode();
            if (statusCode < 200 || statusCode >= 300) {
                InputStream err = conn.getErrorStream();
                String body = err != null ? readUtf8(err) : "";
                if (body.length() > 500) body = body.substring(0, 500);
                throw new IOException("AI endpoint returned HTTP " + statusCode + ": " + body);
            }

            String responseBody;
            try (InputStream in = conn.getInputStream()) {
                responseBody = readUtf8(in);
            }
            JsonNode root = MAPPER.readTree(responseBody);
            JsonNode content = provider == Provider.OLLAMA
                    ? root.path("message").path("content")
                    : root.path("choices").path(0).path("message").path("content");
            if (!content.isTextual() || isBlank(content.asText())) {
                throw new IOException("AI endpoint response did not contain generated text.");
            }
            return content.asText();
        } finally {
            conn.disconnect();
        }
    }

    private static String readUtf8(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            baos.write(buf, 0, n);
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static URI endpoint(Provider provider, String baseUrl) {
        if (isBlank(baseUrl)) {
            throw new IllegalArgumentException("AI endpoint URL is required.");
        }
        String base = baseUrl.trim().replaceAll("/+\\s*$", "");
        URI baseUri = URI.create(base);
        String scheme = baseUri.getScheme() == null ? "" : baseUri.getScheme().toLowerCase(Locale.ROOT);
        String host = baseUri.getHost();
        boolean loopback = host != null && (host.equalsIgnoreCase("localhost")
                || host.equals("127.0.0.1") || host.equals("::1"));
        if (!"https".equals(scheme) && !("http".equals(scheme) && loopback)) {
            throw new IllegalArgumentException("Use HTTPS, except for a local loopback endpoint.");
        }
        if (provider == Provider.OPENAI_COMPATIBLE && baseUri.getPath() != null
                && baseUri.getPath().endsWith("/chat/completions")) {
            return baseUri;
        }
        String suffix = provider == Provider.OLLAMA ? "/api/chat" : "/chat/completions";
        return URI.create(base + suffix);
    }
}