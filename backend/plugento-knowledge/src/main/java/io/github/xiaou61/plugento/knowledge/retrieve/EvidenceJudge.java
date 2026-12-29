package io.github.xiaou61.plugento.knowledge.retrieve;

import java.util.List;
import java.util.Map;

/** 证据判断端口（知识库 v2）：判断候选片段是否为回答问题所必需的事实，并可给出继续检索的扩展词。 */
public interface EvidenceJudge {

    record Candidate(long chunkId, String documentName, String snippet) {}

    /** score 0~10；keywords 为可继续检索的扩展词（可为空）。 */
    record Verdict(int score, List<String> keywords) {
        public Verdict(int score) {
            this(score, List.of());
        }
    }

    /**
     * @param provider 0=自动（配了外部重排用外部，否则大模型判断）1=大模型 2=外部重排
     * @param profileId 判断用 LLM Profile（0=默认模型）
     * @return chunkId → 判断结果；不可用/失败返回 null，调用方回退 RRF 顺序
     */
    Map<Long, Verdict> judge(long workspaceId, String question, List<Candidate> candidates,
            List<String> evidenceSoFar, int provider, int profileId);
}
