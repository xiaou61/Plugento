package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.Json;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 企业文档源同步连接器（R4-11）：内置 http-json、confluence（Confluence REST API）与 feishu-docx（飞书云文档 raw_content）。
 * 凭据通过 secretsEnc 加密存储，调用时以 Map 传入，不落日志。
 */
@Component
public class DocumentSourceConnector {

    public record SourceDoc(String title, String content) {}

    public static final String TYPE_HTTP_JSON = "http-json";
    public static final String TYPE_CONFLUENCE = "confluence";
    public static final String TYPE_FEISHU_DOCX = "feishu-docx";
    public static final Set<String> SUPPORTED_TYPES = Set.of(TYPE_HTTP_JSON, TYPE_CONFLUENCE, TYPE_FEISHU_DOCX);

    private record CachedToken(String token, Instant expiresAt) {}

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final Map<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    public static String normalizeType(String connectorType) {
        String type = connectorType == null || connectorType.isBlank()
                ? TYPE_HTTP_JSON : connectorType.trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_TYPES.contains(type)) {
            throw new IllegalArgumentException("不支持的文档源连接器：" + connectorType
                    + "（支持 http-json / confluence / feishu-docx）");
        }
        return type;
    }

    public static void validate(String connectorType, String configJson, Map<String, String> secrets) {
        String type = normalizeType(connectorType);
        JsonNode config = parseConfig(configJson);
        Map<String, String> clean = secrets == null ? Map.of() : secrets;
        switch (type) {
            case TYPE_HTTP_JSON -> {
                String url = config.path("url").asText("").trim();
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    throw new IllegalArgumentException("文档源 url 仅支持 http/https");
                }
            }
            case TYPE_CONFLUENCE -> {
                requireHttpUrl(config.path("baseUrl").asText(""), "Confluence 配置需要 baseUrl（http/https）");
                if (config.path("spaceKey").asText("").trim().isEmpty()) {
                    throw new IllegalArgumentException("Confluence 配置需要 spaceKey");
                }
                if (clean.getOrDefault("email", "").isBlank() || clean.getOrDefault("apiToken", "").isBlank()) {
                    throw new IllegalArgumentException("Confluence 需要凭据 email 与 apiToken");
                }
            }
            case TYPE_FEISHU_DOCX -> {
                String base = config.path("apiBaseUrl").asText("").trim();
                if (!base.isEmpty()) {
                    requireHttpUrl(base, "飞书 apiBaseUrl 仅支持 http/https");
                }
                JsonNode ids = config.path("documentIds");
                if (ids == null || !ids.isArray() || ids.isEmpty()) {
                    throw new IllegalArgumentException("飞书文档源配置需要非空 documentIds 数组");
                }
                if (clean.getOrDefault("appId", "").isBlank() || clean.getOrDefault("appSecret", "").isBlank()) {
                    throw new IllegalArgumentException("飞书文档源需要凭据 appId 与 appSecret");
                }
            }
            default -> throw new IllegalArgumentException("不支持的文档源连接器：" + type);
        }
    }

    public List<SourceDoc> fetch(String connectorType, String configJson, Map<String, String> secrets) {
        String type = normalizeType(connectorType);
        Map<String, String> clean = secrets == null ? Map.of() : secrets;
        validate(type, configJson, clean);
        JsonNode config = parseConfig(configJson);
        return switch (type) {
            case TYPE_HTTP_JSON -> fetchHttpJson(config);
            case TYPE_CONFLUENCE -> fetchConfluence(config, clean);
            case TYPE_FEISHU_DOCX -> fetchFeishuDocx(config, clean);
            default -> throw new IllegalArgumentException("不支持的文档源连接器：" + type);
        };
    }

    private List<SourceDoc> fetchHttpJson(JsonNode config) {
        String url = config.path("url").asText("").trim();
        JsonNode root = getJson(URI.create(url), Map.of(), "拉取文档源");
        JsonNode array = root.isArray() ? root : root.path("documents");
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
    }

    private List<SourceDoc> fetchConfluence(JsonNode config, Map<String, String> secrets) {
        String base = config.path("baseUrl").asText("").trim().replaceAll("/+$", "");
        String spaceKey = config.path("spaceKey").asText("").trim();
        int limit = Math.max(1, Math.min(100, config.path("limit").asInt(50)));
        String url = base + "/rest/api/content?spaceKey=" + URLEncoder.encode(spaceKey, StandardCharsets.UTF_8)
                + "&type=page&limit=" + limit + "&expand=body.storage";
        String basic = Base64.getEncoder().encodeToString((secrets.get("email") + ":" + secrets.get("apiToken"))
                .getBytes(StandardCharsets.UTF_8));
        JsonNode root = getJson(URI.create(url), Map.of("Authorization", "Basic " + basic), "拉取 Confluence 文档");
        JsonNode results = root.path("results");
        if (!results.isArray()) {
            throw new IllegalArgumentException("Confluence 响应缺少 results 数组");
        }
        List<SourceDoc> docs = new ArrayList<>();
        for (JsonNode page : results) {
            String storage = page.path("body").path("storage").path("value").asText("");
            String text = htmlToText(storage);
            if (text.isBlank()) {
                continue;
            }
            String title = page.path("title").asText("").trim();
            if (title.isEmpty()) {
                title = "Confluence 页面 " + page.path("id").asText("");
            }
            docs.add(new SourceDoc(title, text));
        }
        return docs;
    }

    private List<SourceDoc> fetchFeishuDocx(JsonNode config, Map<String, String> secrets) {
        String base = config.path("apiBaseUrl").asText("").trim();
        if (base.isEmpty()) {
            base = "https://open.feishu.cn";
        }
        base = base.replaceAll("/+$", "");
        String appId = secrets.get("appId");
        String appSecret = secrets.get("appSecret");
        String token = feishuTenantToken(base, appId, appSecret);
        List<SourceDoc> docs = new ArrayList<>();
        for (JsonNode idNode : config.path("documentIds")) {
            String docId = idNode.asText("").trim();
            if (docId.isEmpty()) {
                continue;
            }
            JsonNode root = getJson(URI.create(base + "/open-apis/docx/v1/documents/"
                            + URLEncoder.encode(docId, StandardCharsets.UTF_8) + "/raw_content"),
                    Map.of("Authorization", "Bearer " + token), "拉取飞书文档");
            int code = root.path("code").asInt(0);
            if (code != 0) {
                throw new IllegalStateException("飞书文档 " + docId + " 拉取失败：code=" + code + " "
                        + root.path("msg").asText(""));
            }
            String content = root.path("data").path("content").asText("");
            if (!content.isBlank()) {
                docs.add(new SourceDoc("飞书文档-" + docId, content));
            }
        }
        return docs;
    }

    private String feishuTenantToken(String base, String appId, String appSecret) {
        String cacheKey = base + "\u0000" + appId + "\u0000" + appSecret;
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return cached.token();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app_id", appId);
        body.put("app_secret", appSecret);
        JsonNode root = postJson(URI.create(base + "/open-apis/auth/v3/tenant_access_token/internal"), body,
                "获取飞书 tenant_access_token");
        int code = root.path("code").asInt(0);
        String token = root.path("tenant_access_token").asText("");
        if (code != 0 || token.isBlank()) {
            throw new IllegalStateException("获取飞书 tenant_access_token 失败：code=" + code + " "
                    + root.path("msg").asText(""));
        }
        long expire = Math.max(60, root.path("expire").asLong(7200));
        tokenCache.put(cacheKey, new CachedToken(token, Instant.now().plusSeconds(expire - 30)));
        return token;
    }

    private JsonNode getJson(URI uri, Map<String, String> headers, String action) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).GET();
            headers.forEach(builder::header);
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException(action + "失败：HTTP " + response.statusCode());
            }
            return Json.mapper().readTree(response.body() == null || response.body().isBlank() ? "{}" : response.body());
        } catch (RuntimeException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(action + "被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException(action + "失败：" + e.getMessage(), e);
        }
    }

    private JsonNode postJson(URI uri, Object body, String action) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException(action + "失败：HTTP " + response.statusCode());
            }
            return Json.mapper().readTree(response.body() == null || response.body().isBlank() ? "{}" : response.body());
        } catch (RuntimeException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(action + "被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException(action + "失败：" + e.getMessage(), e);
        }
    }

    private static JsonNode parseConfig(String configJson) {
        try {
            JsonNode node = Json.mapper().readTree(configJson == null || configJson.isBlank() ? "{}" : configJson);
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

    private static void requireHttpUrl(String value, String message) {
        if (value == null || !(value.startsWith("http://") || value.startsWith("https://"))) {
            throw new IllegalArgumentException(message);
        }
    }

    static String htmlToText(String html) {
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
