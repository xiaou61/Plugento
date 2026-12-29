package io.github.xiaou61.plugento.knowledge.connectors;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** http-json：GET 配置的 URL，读取 JSON 数组或 {"documents":[...]} 中的 {title, content}（可选 id/url）。 */
public class HttpJsonConnector implements KnowledgeConnector {

    public static final String TYPE = "http-json";

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(String configJson, Map<String, String> secrets) {
        JsonNode config = HttpSupport.parseConfig(configJson);
        String url = config.path("url").asText("").trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException("文档源 url 仅支持 http/https");
        }
    }

    @Override
    public Batch fetch(String configJson, Map<String, String> secrets, String cursorJson) {
        JsonNode config = HttpSupport.parseConfig(configJson);
        String url = config.path("url").asText("").trim();
        JsonNode root = HttpSupport.getJson(URI.create(url), Map.of(), "拉取文档源");
        JsonNode array = root.isArray() ? root : root.path("documents");
        if (array == null || !array.isArray()) {
            throw new IllegalArgumentException("文档源响应需为 JSON 数组或 {\"documents\":[...]}");
        }
        List<Doc> docs = new ArrayList<>();
        int index = 0;
        for (JsonNode item : array) {
            index++;
            String content = item.path("content").asText("");
            if (content.isBlank()) {
                continue;
            }
            String title = item.path("title").asText("").trim();
            if (title.isEmpty()) {
                title = "文档" + index;
            }
            String externalId = item.path("id").asText("").trim();
            if (externalId.isEmpty()) {
                externalId = title;
            }
            String sourceUrl = item.path("url").asText("").trim();
            docs.add(new Doc(title, content, externalId, sourceUrl.isEmpty() ? null : sourceUrl));
        }
        return new Batch(docs, true, null);
    }
}
