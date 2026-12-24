package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 企业文档源同步连接器（rc.3 知识库 Phase 3）：内置 http-json，GET 配置的 url，
 * 期望响应 JSON 数组（或 {"documents":[...]}），每项 {"title","content"}；每项作为 markdown 文档写入知识库。
 */
@Component
public class DocumentSourceConnector {

    public record SourceDoc(String title, String content) {}

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public List<SourceDoc> fetch(String configJson) {
        JsonNode config;
        try {
            config = Json.mapper().readTree(configJson == null || configJson.isBlank() ? "{}" : configJson);
        } catch (Exception e) {
            throw new IllegalArgumentException("文档源配置不是合法 JSON");
        }
        String url = config.path("url").asText("").trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException("文档源 url 仅支持 http/https");
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("文档源返回 HTTP " + response.statusCode());
            }
            JsonNode root = Json.mapper().readTree(response.body());
            JsonNode array = root != null && root.isArray() ? root : root == null ? null : root.path("documents");
            if (array == null || !array.isArray()) {
                throw new IllegalArgumentException("文档源响应需为 JSON 数组或 {\"documents\":[...]}");
            }
            List<SourceDoc> docs = new ArrayList<>();
            for (JsonNode item : array) {
                String content = item.path("content").asText("");
                if (content.isBlank()) {
                    continue;
                }
                String title = item.path("title").asText("").trim();
                if (title.isEmpty()) {
                    title = "文档" + (docs.size() + 1);
                }
                docs.add(new SourceDoc(title, content));
            }
            return docs;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("拉取文档源失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("拉取文档源被中断", e);
        }
    }
}
