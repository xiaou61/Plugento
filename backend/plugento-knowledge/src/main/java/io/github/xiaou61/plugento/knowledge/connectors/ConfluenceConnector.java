package io.github.xiaou61.plugento.knowledge.connectors;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Confluence：按空间分页拉取页面（默认每页 50、最多 50 页），HTML 转纯文本；超出页数上限时不做归档。 */
public class ConfluenceConnector implements KnowledgeConnector {

    public static final String TYPE = "confluence";

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(String configJson, Map<String, String> secrets) {
        JsonNode config = HttpSupport.parseConfig(configJson);
        Map<String, String> clean = secrets == null ? Map.of() : secrets;
        HttpSupport.requireHttpUrl(config.path("baseUrl").asText("").trim(),
                "Confluence 配置需要 baseUrl（http/https）");
        if (config.path("spaceKey").asText("").trim().isEmpty()) {
            throw new IllegalArgumentException("Confluence 配置需要 spaceKey");
        }
        if (clean.getOrDefault("email", "").isBlank() || clean.getOrDefault("apiToken", "").isBlank()) {
            throw new IllegalArgumentException("Confluence 需要凭据 email 与 apiToken");
        }
    }

    @Override
    public Batch fetch(String configJson, Map<String, String> secrets, String cursorJson) {
        JsonNode config = HttpSupport.parseConfig(configJson);
        Map<String, String> clean = secrets == null ? Map.of() : secrets;
        validate(configJson, clean);
        String base = config.path("baseUrl").asText("").trim().replaceAll("/+$", "");
        String spaceKey = config.path("spaceKey").asText("").trim();
        int limit = Math.max(1, Math.min(100, config.path("limit").asInt(50)));
        int maxPages = Math.max(1, Math.min(50, config.path("maxPages").asInt(10)));
        String basic = Base64.getEncoder().encodeToString((clean.get("email") + ":" + clean.get("apiToken"))
                .getBytes(StandardCharsets.UTF_8));
        Map<String, String> headers = Map.of("Authorization", "Basic " + basic);
        List<Doc> docs = new ArrayList<>();
        int start = 0;
        boolean truncated = false;
        for (int pageNo = 0; pageNo < maxPages; pageNo++) {
            String url = base + "/rest/api/content?spaceKey=" + URLEncoder.encode(spaceKey, StandardCharsets.UTF_8)
                    + "&type=page&limit=" + limit + "&start=" + start + "&expand=body.storage";
            JsonNode root = HttpSupport.getJson(URI.create(url), headers, "拉取 Confluence 文档");
            JsonNode results = root.path("results");
            if (!results.isArray()) {
                throw new IllegalArgumentException("Confluence 响应缺少 results 数组");
            }
            if (results.isEmpty()) {
                break;
            }
            for (JsonNode page : results) {
                String storage = page.path("body").path("storage").path("value").asText("");
                String text = HttpSupport.htmlToText(storage);
                if (text.isBlank()) {
                    continue;
                }
                String id = page.path("id").asText("");
                String title = page.path("title").asText("").trim();
                if (title.isEmpty()) {
                    title = "Confluence 页面 " + id;
                }
                String externalId = id.isEmpty() ? title : id;
                String sourceUrl = id.isEmpty() ? null : base + "/pages/" + id;
                docs.add(new Doc(title, text, externalId, sourceUrl));
            }
            if (results.size() < limit) {
                break;
            }
            start += results.size();
            if (pageNo == maxPages - 1) {
                truncated = true;
            }
        }
        return new Batch(docs, !truncated, null);
    }
}
