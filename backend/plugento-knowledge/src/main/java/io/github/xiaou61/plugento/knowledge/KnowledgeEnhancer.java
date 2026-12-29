package io.github.xiaou61.plugento.knowledge;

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

/**
 * 检索查询增强（由平台设置 knowledge.queryRewrite 开关控制）：把用户问题改写为 2 个不同措辞的检索查询；
 * 判断/改写模型取 knowledge.judgeProfileId（0=默认 LLM Profile）；模型不可用或解析失败时回退原始查询。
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
            int profileId = settings.get("knowledge.judgeProfileId") instanceof Number number
                    ? number.intValue() : 0;
            String out = complete(workspaceId, profileId,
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

    private String complete(long workspaceId, int profileId, String system, String user) {
        StringBuilder out = new StringBuilder();
        modelGateway.stream(new ModelRequest(profileId > 0 ? String.valueOf(profileId) : null,
                String.valueOf(workspaceId), null,
                List.of(new ChatMessage("system", system), new ChatMessage("user", user)), List.of()),
                chunk -> {
                    if (chunk.textDelta() != null) {
                        out.append(chunk.textDelta());
                    }
                });
        return out.toString().trim();
    }
}
