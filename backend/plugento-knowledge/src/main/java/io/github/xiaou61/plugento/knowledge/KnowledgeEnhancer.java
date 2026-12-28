package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 知识检索增强（rc.3 Phase 3，纯用现有模型网关、不引新依赖，由平台设置开关控制）：
 * 查询改写（knowledge.queryRewrite）与检索结果重排（knowledge.rerank）；模型不可用/解析失败时回退原始行为。
 */
@Component
public class KnowledgeEnhancer {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeEnhancer.class);

    private final ModelGateway modelGateway;
    private final PlatformSettingsApi settingsApi;

    public KnowledgeEnhancer(ModelGateway modelGateway, PlatformSettingsApi settingsApi) {
        this.modelGateway = modelGateway;
        this.settingsApi = settingsApi;
    }

    public List<String> rewriteQueries(long workspaceId, String query) {
        return rewriteQueries(workspaceId, query, settingsApi.effectiveValues(workspaceId));
    }

    /** 复用调用方已读取的设置快照，避免一次检索重复查 workspace_settings。 */
    public List<String> rewriteQueries(long workspaceId, String query, Map<String, Object> settings) {
        String original = query == null ? "" : query.trim();
        if (original.isEmpty() || !Boolean.TRUE.equals(settings.get("knowledge.queryRewrite"))) {
            return List.of(original);
        }
        try {
            String out = complete(workspaceId,
                    "你是检索查询改写助手：把用户问题改写为 2 个不同措辞的中文检索查询，每行一个，不要编号和解释。",
                    original);
            List<String> queries = new ArrayList<>();
            queries.add(original);
            for (String line : out.split("\\R")) {
                String text = line.replaceFirst("^[-*\\d.、\\s]+", "").trim();
                if (!text.isEmpty() && text.length() <= 200 && !queries.contains(text) && queries.size() < 3) {
                    queries.add(text);
                }
            }
            return queries;
        } catch (RuntimeException e) {
            log.debug("查询改写失败，使用原始查询：{}", e.getMessage());
            return List.of(original);
        }
    }

    /** 对候选结果按模型相关性重排；失败时保持原顺序。 */
    public List<KnowledgeService.Hit> rerank(long workspaceId, String query, List<KnowledgeService.Hit> hits) {
        return rerank(workspaceId, query, hits, settingsApi.effectiveValues(workspaceId));
    }

    /** 复用调用方已读取的设置快照，避免一次检索重复查 workspace_settings。 */
    public List<KnowledgeService.Hit> rerank(long workspaceId, String query, List<KnowledgeService.Hit> hits,
            Map<String, Object> settings) {
        if (hits == null || hits.size() <= 1 || query == null || query.isBlank()
                || !Boolean.TRUE.equals(settings.get("knowledge.rerank"))) {
            return hits;
        }
        try {
            StringBuilder prompt = new StringBuilder("问题：").append(query.trim()).append("\n候选：\n");
            int max = Math.min(hits.size(), 12);
            for (int i = 0; i < max; i++) {
                String text = hits.get(i).text() == null ? "" : hits.get(i).text().replace('\n', ' ');
                prompt.append(i).append(". ").append(text.length() > 300 ? text.substring(0, 300) : text).append('\n');
            }
            prompt.append("请按与问题的相关性给每个候选取 0~10 分，只输出 JSON 对象，例如 {\"0\":8,\"1\":3}。");
            String out = complete(workspaceId, "你是检索结果重排助手，只输出 JSON 对象，不要解释。", prompt.toString());
            int start = out.indexOf('{');
            int end = out.lastIndexOf('}');
            if (start < 0 || end <= start) {
                return hits;
            }
            JsonNode node = Json.mapper().readTree(out.substring(start, end + 1));
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < max; i++) {
                order.add(i);
            }
            order.sort((a, b) -> Double.compare(node.path(String.valueOf(b)).asDouble(0),
                    node.path(String.valueOf(a)).asDouble(0)));
            List<KnowledgeService.Hit> reordered = new ArrayList<>();
            for (int index : order) {
                reordered.add(hits.get(index));
            }
            for (int i = max; i < hits.size(); i++) {
                reordered.add(hits.get(i));
            }
            return reordered;
        } catch (Exception e) {
            log.debug("检索重排失败，保持原顺序：{}", e.getMessage());
            return hits;
        }
    }

    private String complete(long workspaceId, String system, String user) {
        StringBuilder out = new StringBuilder();
        modelGateway.stream(new ModelRequest(null, String.valueOf(workspaceId), null,
                List.of(new ChatMessage("system", system), new ChatMessage("user", user)), List.of()),
                chunk -> {
                    if (chunk.textDelta() != null) {
                        out.append(chunk.textDelta());
                    }
                });
        return out.toString().trim();
    }
}
