package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.TokenEstimates;
import io.github.xiaou61.plugento.kernel.api.context.ContextAugmenter;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.knowledge.persistence.MemoryRow;
import io.github.xiaou61.plugento.knowledge.persistence.SessionSummaryRow;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** 记忆上下文增强：注入会话纪要（滚动摘要）与当前用户/Agent 可见的长期记忆，并异步触发摘要更新。 */
@Service
public class MemoryContextAugmenter implements ContextAugmenter {

    private final MemoryService memoryService;
    private final PlatformSettingsApi settingsApi;

    public MemoryContextAugmenter(MemoryService memoryService, PlatformSettingsApi settingsApi) {
        this.memoryService = memoryService;
        this.settingsApi = settingsApi;
    }

    @Override
    public String name() {
        return "memory";
    }

    @Override
    public ContextAugmentation augment(ContextRequest request) {
        if (!settingsApi.isFeatureEnabled(request.workspaceId(), "knowledge")) {
            return ContextAugmentation.empty();
        }
        try {
            int maxMemories = settingsApi.getInt(request.workspaceId(), "memory.maxInjected");
            boolean autoSummarize = settingsApi.getBoolean(request.workspaceId(), "memory.autoSummarize");
            int contextWindow = request.contextWindow() == null || request.contextWindow() < 1024
                    ? 128000 : request.contextWindow();
            int tokenBudget = Math.min(1000, Math.max(150, (int) (contextWindow * 0.10)));

            SessionSummaryRow summary = memoryService.summary(request.sessionId());
            List<MemoryRow> memories = memoryService.listForContext(request.workspaceId(), request.userId(),
                    request.agentProfileId());
            StringBuilder block = new StringBuilder();
            int usedTokens = 0;
            boolean hasSummary = summary != null && summary.summary != null && !summary.summary.isBlank();
            if (hasSummary) {
                String header = "【会话纪要】（较早对话摘要，供延续上下文参考）\n";
                int headerTokens = TokenEstimates.estimate(header);
                String text = summary.summary.strip();
                int available = Math.max(60, tokenBudget - headerTokens);
                if (TokenEstimates.estimate(text) > available) {
                    text = TokenEstimates.truncateToTokens(text, available);
                }
                block.append(header).append(text);
                usedTokens += headerTokens + TokenEstimates.estimate(text);
            }
            int injected = 0;
            if (!memories.isEmpty()) {
                String header = "【长期记忆】（用户偏好与已确认口径，仅作参考）\n";
                int headerTokens = TokenEstimates.estimate(header);
                if (injected == 0 && !block.isEmpty() && usedTokens + headerTokens + 20 > tokenBudget) {
                    // 纪要已占满预算时不再追加长期记忆
                } else {
                    StringBuilder memoryBlock = new StringBuilder();
                    int memoryTokens = headerTokens;
                    for (MemoryRow memory : memories) {
                        if (injected >= maxMemories) {
                            break;
                        }
                        String line = "- " + memory.title + "：" + truncate(memory.content, 300) + "\n";
                        int lineTokens = TokenEstimates.estimate(line);
                        if (injected > 0 && usedTokens + memoryTokens + lineTokens > tokenBudget) {
                            break;
                        }
                        if (injected == 0 && usedTokens + memoryTokens + lineTokens > tokenBudget) {
                            int available = Math.max(40, tokenBudget - usedTokens - memoryTokens - 4);
                            line = "- " + memory.title + "：" + TokenEstimates.truncateToTokens(
                                    truncate(memory.content, 300), available) + "\n";
                            lineTokens = TokenEstimates.estimate(line);
                        }
                        memoryBlock.append(line);
                        memoryTokens += lineTokens;
                        injected++;
                    }
                    if (injected > 0) {
                        if (!block.isEmpty()) {
                            block.append("\n\n");
                        }
                        block.append(header).append(memoryBlock);
                        usedTokens += memoryTokens;
                    }
                }
            }
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("memories", injected);
            attributes.put("hasSummary", hasSummary);
            attributes.put("tokensEstimate", usedTokens);
            attributes.put("tokenBudget", tokenBudget);
            if (autoSummarize) {
                Thread.ofVirtual().name("memory-summary-" + request.sessionId()).start(
                        () -> memoryService.maybeSummarize(request.workspaceId(), request.userId(),
                                request.sessionId()));
            }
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
