package io.github.xiaou61.plugento.knowledge.connectors;

import io.github.xiaou61.plugento.common.util.Utils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** 连接器共用的 HTTP 工具与配置解析。 */
public final class HttpSupport {

    static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private HttpSupport() {}

    static String getText(URI uri, Map<String, String> headers, String action, long timeoutSeconds) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(timeoutSeconds)).GET();
            headers.forEach(builder::header);
            HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException(action + "失败：HTTP " + response.statusCode());
            }
            return response.body() == null ? "" : response.body();
        } catch (RuntimeException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(action + "被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException(action + "失败：" + e.getMessage(), e);
        }
    }

    static JsonNode getJson(URI uri, Map<String, String> headers, String action) {
        String body = getText(uri, headers, action, 15);
        try {
            return Utils.jsonMapper().readTree(body.isBlank() ? "{}" : body);
        } catch (Exception e) {
            throw new IllegalStateException(action + "失败：响应不是合法 JSON");
        }
    }

    static JsonNode postJson(URI uri, Object body, String action) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Utils.stringify(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException(action + "失败：HTTP " + response.statusCode());
            }
            String text = response.body();
            return Utils.jsonMapper().readTree(text == null || text.isBlank() ? "{}" : text);
        } catch (RuntimeException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(action + "被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException(action + "失败：" + e.getMessage(), e);
        }
    }

    static JsonNode parseConfig(String configJson) {
        try {
            JsonNode node = Utils.jsonMapper().readTree(configJson == null || configJson.isBlank() ? "{}" : configJson);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("文档源配置必须为 JSON 对象");
            }
            return node;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("文档源配置不是合法 JSON");
        }
    }

    static void requireHttpUrl(String value, String message) {
        if (value == null || !(value.startsWith("http://") || value.startsWith("https://"))) {
            throw new IllegalArgumentException(message);
        }
    }

    public static String htmlToText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String text = html.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(p|div|li|h[1-6]|tr)>", "\n")
                .replaceAll("(?s)<[^>]+>", "");
        text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
        return text.replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").trim();
    }
}
