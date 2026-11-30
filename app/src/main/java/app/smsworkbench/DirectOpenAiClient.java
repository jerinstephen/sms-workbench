package app.smsworkbench;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;

final class DirectOpenAiClient {
    static final String RESPONSES_URL = "https://api.openai.com/v1/responses";
    private static final int TIMEOUT_MS = 20_000;
    private static final long RETRY_BACKOFF_MS = 1_200L;

    static void testConnection(String apiKey, String model) throws IOException {
        String payload = DirectVendorCategorizer.buildTestRequestJson(model);
        postWithRetry(RESPONSES_URL, apiKey, payload, new AtomicBoolean(false));
    }

    static Map<String, DirectVendorCategorizer.Suggestion> suggestCategories(
            String apiKey, String model, List<String> vendors, List<String> categories,
            AtomicBoolean cancelled, IntConsumer onAskedCount) throws IOException {
        var all = new LinkedHashMap<String, DirectVendorCategorizer.Suggestion>();
        Set<String> allowedCategories = new LinkedHashSet<>(categories);
        int asked = 0;
        for (var batch : DirectVendorCategorizer.batches(vendors)) {
            if (cancelled.get()) break;
            String payload = DirectVendorCategorizer.buildRequestJson(model, batch, categories);
            String response = postWithRetry(RESPONSES_URL, apiKey, payload, cancelled);
            if (cancelled.get()) break;
            asked += batch.size();
            if (onAskedCount != null) onAskedCount.accept(asked);
            all.putAll(DirectVendorCategorizer.parseAndValidateResponse(response, new LinkedHashSet<>(batch), allowedCategories));
        }
        return all;
    }

    private static String postWithRetry(String endpoint, String apiKey, String jsonPayload, AtomicBoolean cancelled) throws IOException {
        URL url = new URL(endpoint);
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("HTTPS is required for direct OpenAI calls.");
        }
        IOException lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            if (cancelled.get()) throw new IOException("Cancelled.");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            try {
                byte[] bytes = jsonPayload.getBytes(StandardCharsets.UTF_8);
                conn.getOutputStream().write(bytes);
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    return readStream(conn.getInputStream());
                }
                String err = readStream(conn.getErrorStream());
                lastError = new IOException("OpenAI API returned HTTP " + code + (err.isEmpty() ? "" : ": " + err));
                if ((code == 429 || code >= 500) && attempt == 0 && !cancelled.get()) {
                    try { Thread.sleep(RETRY_BACKOFF_MS); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted.", ie);
                    }
                    continue;
                }
                throw lastError;
            } finally {
                conn.disconnect();
            }
        }
        throw lastError != null ? lastError : new IOException("OpenAI API request failed.");
    }

    private static String readStream(InputStream in) throws IOException {
        if (in == null) return "";
        byte[] buf = in.readAllBytes();
        return new String(buf, StandardCharsets.UTF_8);
    }
}
