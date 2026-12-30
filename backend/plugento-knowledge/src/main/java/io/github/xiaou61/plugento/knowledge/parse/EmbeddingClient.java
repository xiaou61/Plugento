package io.github.xiaou61.plugento.knowledge.parse;

import io.github.xiaou61.plugento.common.util.Utils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** OpenAI 兼容 /embeddings 客户端（JDK HttpClient，无额外 SDK）。 */
public final class EmbeddingClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private EmbeddingClient() {}

    public static float[] embed(String baseUrl, String model, String apiKey, String text) {
        return embed(baseUrl, model, apiKey, text, null);
    }

    public static float[] embed(String baseUrl, String model, String apiKey, String text, Integer dimensions) {
        try {
            String base = baseUrl.replaceAll("/+$", "");
            // 火山方舟的多模态 embedding 模型只支持 /embeddings/multimodal，请求/响应结构也与 OpenAI 不同
            boolean arkMultimodal = model != null && model.startsWith("doubao-embedding-vision")
                    || base.contains("volces.com/api/v3");
            if (arkMultimodal) {
                return embedArkMultimodal(base, model, apiKey, text, dimensions);
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("input", text);
            JsonNode root = postJson(base + "/embeddings", apiKey, body);
            JsonNode data = root.path("data");
            if (!data.isArray() || data.isEmpty()) {
                throw new IllegalStateException("Embedding 服务未返回向量");
            }
            return toVector(data.get(0).path("embedding"));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Embedding 服务不可用：" + e.getClass().getSimpleName(), e);
        }
    }

    private static float[] embedArkMultimodal(String base, String model, String apiKey, String text,
            Integer dimensions) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("input", java.util.List.of(Map.of("type", "text", "text", text)));
        if (dimensions != null && dimensions > 0) {
            body.put("dimensions", dimensions);
        }
        JsonNode root = postJson(base + "/embeddings/multimodal", apiKey, body);
        JsonNode data = root.path("data");
        JsonNode vector = data.isArray() && !data.isEmpty() ? data.get(0).path("embedding") : data.path("embedding");
        return toVector(vector);
    }

    private static JsonNode postJson(String url, String apiKey, Map<String, Object> body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Utils.stringify(body), StandardCharsets.UTF_8));
        if (apiKey != null && !apiKey.isBlank()) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Embedding 服务响应异常：HTTP " + response.statusCode());
        }
        return Utils.jsonMapper().readTree(response.body());
    }

    private static float[] toVector(JsonNode vector) {
        if (vector == null || !vector.isArray() || vector.isEmpty()) {
            throw new IllegalStateException("Embedding 服务未返回向量");
        }
        float[] out = new float[vector.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = (float) vector.get(i).asDouble();
        }
        return out;
    }

    public static byte[] toBytes(float[] vector) {
        if (vector == null) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : vector) {
            buffer.putFloat(value);
        }
        return buffer.array();
    }

    public static float[] fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length < 4) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] out = new float[bytes.length / 4];
        for (int i = 0; i < out.length; i++) {
            out[i] = buffer.getFloat();
        }
        return out;
    }

    public static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0.0;
        }
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0 || normB == 0) {
            return 0.0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    public static List<float[]> embedAll(String baseUrl, String model, String apiKey, List<String> texts) {
        List<float[]> out = new ArrayList<>(texts.size());
        for (String text : texts) {
            out.add(embed(baseUrl, model, apiKey, text));
        }
        return out;
    }
}
