package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.kernel.api.context.ContextAugmenter;
import io.github.xiaou61.plugento.knowledge.persistence.MemoryRow;
import io.github.xiaou61.plugento.knowledge.persistence.SessionSummaryRow;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** 记忆上下文增强：注入会话纪要（滚动摘要）与当前用户/Agent 可见的长期记忆，并异步触发摘要更新。 */
@Service
@ConditionalOnProperty(prefix = "plugento.knowledge", name = "enabled", havingValue = "true")
public class MemoryContextAugmenter implements ContextAugmenter {

    private static final int MAX_MEMORIES = 10;

    private final MemoryService memoryService;

    public MemoryContextAugmenter(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @Override
    public String name() {
        return "memory";
    }

    @Override
    public ContextAugmentation augment(ContextRequest request) {
        try {
            SessionSummaryRow summary = memoryService.summary(request.sessionId());
            List<MemoryRow> memories = memoryService.listForContext(request.workspaceId(), request.userId(),
                    request.agentProfileId());
            StringBuilder block = new StringBuilder();
            if (summary != null && summary.summary != null && !summary.summary.isBlank()) {
                block.append("【会话纪要】（较早对话摘要，供延续上下文参考）\n").append(summary.summary.strip());
            }
            if (!memories.isEmpty()) {
                if (!block.isEmpty()) {
                    block.append("\n\n");
                }
                block.append("【长期记忆】（用户偏好与已确认口径，仅作参考）\n");
                int count = 0;
                for (MemoryRow memory : memories) {
                    if (count >= MAX_MEMORIES) {
                        break;
                    }
                    count++;
                    block.append("- ").append(memory.title).append("：")
                            .append(truncate(memory.content, 300)).append('\n');
                }
            }
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("memories", Math.min(MAX_MEMORIES, memories.size()));
            attributes.put("hasSummary", summary != null && summary.summary != null && !summary.summary.isBlank());
            Thread.ofVirtual().name("memory-summary-" + request.sessionId()).start(
                    () -> memoryService.maybeSummarize(request.workspaceId(), request.userId(), request.sessionId()));
            if (block.isEmpty()) {
                return new ContextAugmentation("", List.of(), attributes);
            }
            return new ContextAugmentation(block.toString(), List.of(), attributes);
        } catch (RuntimeException e) {
            return ContextAugmentation.empty();
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replaceAll("[\\r\\n]+", " ").trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max) + "…";
    }
}
