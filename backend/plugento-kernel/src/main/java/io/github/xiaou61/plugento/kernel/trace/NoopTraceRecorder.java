package io.github.xiaou61.plugento.kernel.trace;

import io.github.xiaou61.plugento.kernel.api.trace.TraceIds;
import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 可观测模块未装配时的空实现：仍维护 seq / spanId 供确认步骤等核心流程使用，
 * 不组装、不落库任何追踪数据。
 */
public class NoopTraceRecorder implements TraceRecorder {

    private final Map<Long, AtomicInteger> seqByRun = new ConcurrentHashMap<>();

    @Override
    public int nextSeq(long runId) {
        return seqByRun.computeIfAbsent(runId, ignored -> new AtomicInteger()).incrementAndGet();
    }

    @Override
    public void clearSeq(long runId) {
        seqByRun.remove(runId);
    }

    @Override
    public String newSpanId() {
        return TraceIds.spanId();
    }

    @Override
    public void recordSpan(Span span) {}

    @Override
    public void recordEvent(Event event) {}

    @Override
    public void recordRun(RunSummary run) {}
}
