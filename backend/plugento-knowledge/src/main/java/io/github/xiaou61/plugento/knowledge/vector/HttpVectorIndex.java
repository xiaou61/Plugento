package io.github.xiaou61.plugento.knowledge.vector;

import io.github.xiaou61.plugento.common.util.Utils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * 外部向量库适配器（rc.3 知识库 Phase 3）：POST {baseUrl}/search、/upsert、/delete，
 * 请求/响应均为 JSON；未配置或调用失败时检索返回空（关键词检索仍可用，不影响主流程）。
 */
public class HttpVectorIndex implements VectorIndex {

    private static final Logger log = LoggerFactory.getLogger(HttpVectorIndex.class);

    private final String baseUrl;
    private final String apiKey;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public HttpVectorIndex(String baseUrl, String apiKey) {
        String trimmed = baseUrl == null ? "" : baseUrl.trim();
        this.baseUrl = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    @Override
    public List<Match> search(long workspaceId, List<Long> kbIds, float[] queryVector, int topK,
            Long embeddingProfileId, String embeddingModel) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("workspaceId", workspaceId);
            body.put("kbIds", kbIds);
            body.put("vector", toList(queryVector));
            body.put("topK", topK);
            if (embeddingProfileId != null) {
                body.put("embeddingProfileId", embeddingProfileId);
            }
            if (embeddingModel != null && !embeddingModel.isBlank()) {
                body.put("embeddingModel", embeddingModel);
            }
            JsonNode root = post("/search", Utils.stringifyOrFallback(body, "{}"));
            JsonNode array = root == null ? null : root.isArray() ? root : root.path("matches");
            List<Match> out = new ArrayList<>();
            if (array != null && array.isArray()) {
                for (JsonNode node : array) {
                    long chunkId = node.path("chunkId").asLong(0);
                    double score = node.path("score").asDouble(0);
                    if (chunkId > 0) {
                        out.add(new Match(chunkId, score));
                    }
                }
            }
            return out;
        } catch (RuntimeException e) {
            log.warn("外部向量索引检索失败，仅使用关键词检索：{}", e.getMessage());
            return List.of();
        }
    }

    @Override
    public void upsert(long workspaceId, long kbId, long documentId, List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        try {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Entry entry : entries) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("chunkId", entry.chunkId());
                item.put("vector", toList(entry.vector()));
                list.add(item);
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("workspaceId", workspaceId);
            body.put("kbId", kbId);
            body.put("documentId", documentId);
            body.put("entries", list);
            post("/upsert", Utils.stringifyOrFallback(body, "{}"));
        } catch (RuntimeException e) {
            log.warn("写入外部向量索引失败（doc={}）：{}", documentId, e.getMessage());
        }
    }

    @Override
    public void deleteDocument(long workspaceId, long documentId) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("workspaceId", workspaceId);
            body.put("documentId", documentId);
            post("/delete", Utils.stringifyOrFallback(body, "{}"));
        } catch (RuntimeException e) {
            log.warn("删除外部向量索引失败（doc={}）：{}", documentId, e.getMessage());
        }
    }

    private JsonNode post(String path, String json) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (!apiKey.isEmpty()) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("HTTP " + response.statusCode());
            }
            String body = response.body();
            return body == null || body.isBlank() ? null : Utils.jsonMapper().readTree(body);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("请求被中断", e);
        }
    }

    private static List<Double> toList(float[] vector) {
        List<Double> out = new ArrayList<>(vector == null ? 0 : vector.length);
        if (vector != null) {
            for (float value : vector) {
                out.add((double) value);
            }
        }
        return out;
    }
}
