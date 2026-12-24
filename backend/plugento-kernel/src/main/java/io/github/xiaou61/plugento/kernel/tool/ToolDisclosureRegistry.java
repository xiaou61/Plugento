package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 渐进披露已展开工具登记（ADR-0035）：按 Run 记录 tool_search / tool_describe 返回给模型的完整工具描述，
 * DefaultHarnessEngine 每步经 {@code ToolGateway.disclosedTools} 取回并合并进 ModelRequest.tools。
 * 仅 JVM 内存态（单实例前提）；有界（最近 {@value #MAX_RUNS} 个 Run、每 Run 最多 {@value #MAX_TOOLS_PER_RUN} 个工具）；
 * Run 终态/取消/删除会话/启动恢复时由 ChatService 清理。
 */
@Component
public class ToolDisclosureRegistry {

    private static final int MAX_RUNS = 512;
    private static final int MAX_TOOLS_PER_RUN = 200;

    private final Map<String, LinkedHashMap<String, ToolDescriptor>> byRun =
            Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, LinkedHashMap<String, ToolDescriptor>> eldest) {
                    return size() > MAX_RUNS;
                }
            });

    public void register(String runId, Collection<ToolDescriptor> tools) {
        if (runId == null || runId.isBlank() || tools == null || tools.isEmpty()) {
            return;
        }
        synchronized (byRun) {
            LinkedHashMap<String, ToolDescriptor> known = byRun.computeIfAbsent(runId, ignored -> new LinkedHashMap<>());
            for (ToolDescriptor tool : tools) {
                if (tool == null || tool.name() == null || tool.name().isBlank()) {
                    continue;
                }
                if (known.size() >= MAX_TOOLS_PER_RUN && !known.containsKey(tool.name())) {
                    continue;
                }
                known.putIfAbsent(tool.name(), tool);
            }
        }
    }

    public List<ToolDescriptor> descriptors(String runId) {
        if (runId == null || runId.isBlank()) {
            return List.of();
        }
        synchronized (byRun) {
            LinkedHashMap<String, ToolDescriptor> known = byRun.get(runId);
            return known == null || known.isEmpty() ? List.of() : List.copyOf(known.values());
        }
    }

    public void clear(String runId) {
        if (runId == null || runId.isBlank()) {
            return;
        }
        byRun.remove(runId);
    }
}
