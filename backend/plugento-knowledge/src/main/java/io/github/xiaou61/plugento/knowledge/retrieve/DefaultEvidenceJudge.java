package io.github.xiaou61.plugento.knowledge.retrieve;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 证据判断实现：大模型判断（独立 Profile 可配，批量一次调用、只输出 JSON）或外部 Rerank HTTP。
 * 两路都不可用/失败时返回 null，由调用方回退原始 RRF 顺序。
 */
@Component
public class DefaultEvidenceJudge implements EvidenceJudge {

    private static final Logger log = LoggerFactory.getLogger(DefaultEvidenceJudge.class);

    private final ModelGateway modelGateway;
    private final String rerankUrl;
    private final String rerankApiKey;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public DefaultEvidenceJudge(ModelGateway modelGateway,
            @Value("${plugento.knowledge.rerank-url:}") String rerankUrl,
            @Value("${plugento.knowledge.rerank-api-key:}") String rerankApiKey) {
        this.modelGateway = modelGateway;
        this.rerankUrl = rerankUrl == null ? "" : rerankUrl.trim();
        this.rerankApiKey = rerankApiKey == null ? "" : rerankApiKey.trim();
    }

    @Override
    public Map<Long, Verdict> judge(long workspaceId, String question, List<Candidate> candidates,
            List<String> evidenceSoFar, int provider, int profileId) {
        if (candidates == null || candidates.isEmpty()) {
            return Map.of();
        }
        String effective = switch (provider) {
            case 1 -> "llm";
            case 2 -> rerankUrl.isEmpty() ? "none" : "external";
            default -> rerankUrl.isEmpty() ? "llm" : "external";
        };
        return switch (effective) {
            case "llm" -> judgeByLlm(workspaceId, question, candidates, evidenceSoFar, profileId);
            case "external" -> judgeByExternal(question, candidates);
            default -> null;
        };
    }

    private Map<Long, Verdict> judgeByLlm(long workspaceId, String question, List<Candidate> candidates,
            List<String> evidenceSoFar, int profileId) {
        try {
            StringBuilder user = new StringBuilder("问题：").append(question).append('\n');
            if (evidenceSoFar != null && !evidenceSoFar.isEmpty()) {
                user.append("已找到的证据：\n");
                for (String evidence : evidenceSoFar) {
                    user.append("- ").append(evidence).append('\n');
                }
            }
            user.append("候选片段：\n");
            for (int i = 0; i < candidates.size(); i++) {
                Candidate candidate = candidates.get(i);
                String snippet = candidate.snippet() == null ? "" : candidate.snippet().replace('\n', ' ');
                user.append(i).append(". ").append(snippet).append('\n');
            }
            user.append("请判断每个候选是否为回答问题所必需的事实证据（仅主题相关但不是必要证据不算），"
                    + "按证据价值给 0~10 分，并从高价值片段中提取 0~4 个可用于继续检索的关键词（人名、编号、术语等）。"
                    + "只输出 JSON 对象，例如 {\"0\":{\"score\":8,\"keywords\":[\"关键词\"]}}。");
            StringBuilder out = new StringBuilder();
            modelGateway.stream(new ModelRequest(profileId > 0 ? String.valueOf(profileId) : null,
                    String.valueOf(workspaceId), null,
                    List.of(new ChatMessage("system", "你是知识检索的证据判断助手，只输出 JSON 对象，不要解释。"),
                            new ChatMessage("user", user.toString())),
                    List.of()), chunk -> {
                if (chunk.textDelta() != null) {
                    out.append(chunk.textDelta());
                }
            });
            String text = out.toString();
            int start = text.indexOf('{');
            int end = text.lastIndexOf('}');
            if (start < 0 || end <= start) {
                return null;
            }
            JsonNode node = Utils.jsonMapper().readTree(text.substring(start, end + 1));
            if (node == null || !node.isObject()) {
                return null;
            }
            Map<Long, Verdict> verdicts = new LinkedHashMap<>();
            for (int i = 0; i < candidates.size(); i++) {
                JsonNode item = node.path(String.valueOf(i));
                if (item.isMissingNode() || !item.isObject()) {
                    continue;
                }
                int score = Math.max(0, Math.min(10, item.path("score").asInt(0)));
                List<String> keywords = new ArrayList<>();
                JsonNode keywordNodes = item.path("keywords");
                if (keywordNodes.isArray()) {
                    for (JsonNode keyword : keywordNodes) {
                        String value = keyword.asText("").trim();
                        if (!value.isEmpty() && value.length() <= 40 && !keywords.contains(value)
                                && keywords.size() < 4) {
                            keywords.add(value);
                        }
                    }
                }
                verdicts.put(candidates.get(i).chunkId(), new Verdict(score, keywords));
            }
            return verdicts.isEmpty() ? null : verdicts;
        } catch (RuntimeException e) {
            log.debug("大模型证据判断失败，回退检索顺序：{}", e.getMessage());
            return null;
        } catch (Exception e) {
            log.debug("大模型证据判断解析失败，回退检索顺序：{}", e.getMessage());
            return null;
        }
    }

    private Map<Long, Verdict> judgeByExternal(String question, List<Candidate> candidates) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("query", question);
            body.put("passages", candidates.stream()
                    .map(candidate -> candidate.snippet() == null ? "" : candidate.snippet()).toList());
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(rerankUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Utils.stringifyOrFallback(body, "{}"),
                            StandardCharsets.UTF_8));
            if (!rerankApiKey.isEmpty()) {
                builder.header("Authorization", "Bearer " + rerankApiKey);
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return null;
            }
            JsonNode root = Utils.jsonMapper().readTree(response.body());
            JsonNode results = root.path("results").isArray() ? root.path("results") : root.path("data");
            if (!results.isArray()) {
                return null;
            }
            Map<Long, Verdict> verdicts = new LinkedHashMap<>();
            for (JsonNode item : results) {
                int index = item.path("index").asInt(-1);
                if (index < 0 || index >= candidates.size()) {
                    continue;
                }
                double raw = item.has("score") ? item.path("score").asDouble(0)
                        : item.path("relevance_score").asDouble(0);
                double normalized = raw > 1.0 ? Math.min(1.0, raw / 10.0) : Math.max(0.0, raw);
                verdicts.put(candidates.get(index).chunkId(), new Verdict((int) Math.round(normalized * 10)));
            }
            return verdicts.isEmpty() ? null : verdicts;
        } catch (Exception e) {
            log.debug("外部重排判断失败，回退检索顺序：{}", e.getMessage());
            return null;
        }
    }
}
