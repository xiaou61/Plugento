package io.github.xiaou61.plugento.kernel.api.context;

import java.util.List;
import java.util.Map;

/** 上下文增强扩展点：可选模块（知识库、记忆等）在 NATIVE Run 构造系统提示词时贡献参考块与引用。 */
public interface ContextAugmenter {

    String name();

    ContextAugmentation augment(ContextRequest request);

    record ContextRequest(
            long workspaceId,
            long userId,
            long sessionId,
            long runId,
            Long agentProfileId,
            String query,
            String skillPrompt,
            List<String> attachmentLines,
            Integer contextWindow,
            List<String> recentTurns) {

        public ContextRequest {
            recentTurns = recentTurns == null ? List.of() : List.copyOf(recentTurns);
        }

        public ContextRequest(long workspaceId, long userId, long sessionId, long runId, Long agentProfileId,
                String query, String skillPrompt, List<String> attachmentLines, Integer contextWindow) {
            this(workspaceId, userId, sessionId, runId, agentProfileId, query, skillPrompt, attachmentLines,
                    contextWindow, List.of());
        }

        public ContextRequest(long workspaceId, long userId, long sessionId, long runId, Long agentProfileId,
                String query, String skillPrompt, List<String> attachmentLines) {
            this(workspaceId, userId, sessionId, runId, agentProfileId, query, skillPrompt, attachmentLines,
                    null, List.of());
        }
    }

    record Citation(
            long kbId,
            long documentId,
            long chunkId,
            String documentName,
            String anchor,
            String snippet,
            int rank,
            double score) {}

    record ContextAugmentation(String promptBlock, List<Citation> citations, Map<String, Object> attributes) {

        public static ContextAugmentation empty() {
            return new ContextAugmentation("", List.of(), Map.of());
        }
    }
}
