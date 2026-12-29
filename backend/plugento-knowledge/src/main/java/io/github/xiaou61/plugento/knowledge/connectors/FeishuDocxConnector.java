package io.github.xiaou61.plugento.knowledge.connectors;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;

/** 飞书云文档：按 documentIds 逐个拉取 raw_content，凭据 appId/appSecret 换取并缓存 tenant_access_token。 */
public class FeishuDocxConnector implements KnowledgeConnector {

    public static final String TYPE = "feishu-docx";

    private record CachedToken(String token, Instant expiresAt) {}

    private final Map<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(String configJson, Map<String, String> secrets) {
        JsonNode config = HttpSupport.parseConfig(configJson);
        Map<String, String> clean = secrets == null ? Map.of() : secrets;
        String base = config.path("apiBaseUrl").asText("").trim();
        if (!base.isEmpty()) {
            HttpSupport.requireHttpUrl(base, "飞书 apiBaseUrl 仅支持 http/https");
        }
        JsonNode ids = config.path("documentIds");
        if (ids == null || !ids.isArray() || ids.isEmpty()) {
            throw new IllegalArgumentException("飞书文档源配置需要非空 documentIds 数组");
        }
        if (clean.getOrDefault("appId", "").isBlank() || clean.getOrDefault("appSecret", "").isBlank()) {
            throw new IllegalArgumentException("飞书文档源需要凭据 appId 与 appSecret");
        }
    }

    @Override
    public Batch fetch(String configJson, Map<String, String> secrets, String cursorJson) {
        JsonNode config = HttpSupport.parseConfig(configJson);
        Map<String, String> clean = secrets == null ? Map.of() : secrets;
        validate(configJson, clean);
        String base = config.path("apiBaseUrl").asText("").trim();
        boolean customBase = !base.isEmpty();
        if (base.isEmpty()) {
            base = "https://open.feishu.cn";
        }
        base = base.replaceAll("/+$", "");
        String token = tenantToken(base, clean.get("appId"), clean.get("appSecret"));
        List<Doc> docs = new ArrayList<>();
        for (JsonNode idNode : config.path("documentIds")) {
            String docId = idNode.asText("").trim();
            if (docId.isEmpty()) {
                continue;
            }
            JsonNode root = HttpSupport.getJson(URI.create(base + "/open-apis/docx/v1/documents/"
                            + URLEncoder.encode(docId, StandardCharsets.UTF_8) + "/raw_content"),
                    Map.of("Authorization", "Bearer " + token), "拉取飞书文档");
            int code = root.path("code").asInt(0);
            if (code != 0) {
                throw new IllegalStateException("飞书文档 " + docId + " 拉取失败：code=" + code + " "
                        + root.path("msg").asText(""));
            }
            String content = root.path("data").path("content").asText("");
            if (!content.isBlank()) {
                String url = customBase ? null : "https://feishu.cn/docx/" + docId;
                docs.add(new Doc("飞书文档-" + docId, content, docId, url));
            }
        }
        return new Batch(docs, true, null);
    }

    private String tenantToken(String base, String appId, String appSecret) {
        String cacheKey = base + "\u0000" + appId + "\u0000" + appSecret;
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return cached.token();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app_id", appId);
        body.put("app_secret", appSecret);
        JsonNode root = HttpSupport.postJson(URI.create(base + "/open-apis/auth/v3/tenant_access_token/internal"),
                body, "获取飞书 tenant_access_token");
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
}
