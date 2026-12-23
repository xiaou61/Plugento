package io.github.xiaou61.plugento.kernel.event;

import io.github.xiaou61.plugento.kernel.api.chat.RunStreamEvent;
import io.github.xiaou61.plugento.kernel.api.chat.RunSubscription;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * 一次 Run 的 SSE 事件缓冲与订阅：先回放历史事件，再接实时事件。
 * 事件在内存里按 runId 缓冲（Step 1）；收到 run.finished 时通知订阅者并释放。
 */
@Component
public class RunEventHub {

    private static final class Buffer {
        long nextSeq = 1;
        boolean finished;
        final List<RunStreamEvent> history = new ArrayList<>();
        final List<Subscriber> subscribers = new ArrayList<>();
    }

    /**
     * 单个订阅者的有序投递队列：历史回放与实时事件可能来自不同线程，
     * 统一入队后由同一个 drain 循环按 seq 顺序串行回调，避免并发 send（SseEmitter 已完成）与乱序/重复投递。
     */
    private static final class Subscriber {
        private final Consumer<RunStreamEvent> listener;
        private final Object lock = new Object();
        private final TreeMap<Long, RunStreamEvent> pending = new TreeMap<>();
        private long lastSeq;
        private boolean ready;
        private boolean draining;
        private boolean closed;

        private Subscriber(Consumer<RunStreamEvent> listener, long afterSeq) {
            this.listener = listener;
            this.lastSeq = afterSeq;
        }

        private void enqueue(RunStreamEvent event) {
            synchronized (lock) {
                if (closed || event.seq() <= lastSeq || pending.containsKey(event.seq())) {
                    return;
                }
                pending.put(event.seq(), event);
            }
            drain();
        }

        private void start() {
            synchronized (lock) {
                ready = true;
            }
            drain();
        }

        private void drain() {
            synchronized (lock) {
                if (draining || !ready) {
                    return;
                }
                draining = true;
            }
            while (true) {
                RunStreamEvent next = null;
                synchronized (lock) {
                    if (closed) {
                        pending.clear();
                        draining = false;
                        return;
                    }
                    Map.Entry<Long, RunStreamEvent> entry = pending.pollFirstEntry();
                    if (entry == null) {
                        draining = false;
                        return;
                    }
                    if (entry.getKey() > lastSeq) {
                        lastSeq = entry.getKey();
                        next = entry.getValue();
                    }
                }
                if (next != null) {
                    try {
                        listener.accept(next);
                    } catch (RuntimeException ignored) {
                        // 单个订阅者失败不影响后续事件与其它订阅者
                    }
                }
            }
        }

        private void close() {
            synchronized (lock) {
                closed = true;
                pending.clear();
            }
        }
    }

    private static final int MAX_FINISHED_RUNS = 200;
    private static final long FINISHED_TTL_MILLIS = 10 * 60_000L;

    private final Map<Long, Buffer> runs = new HashMap<>();
    private final java.util.LinkedHashMap<Long, Long> finishedAt = new java.util.LinkedHashMap<>();

    public void publish(long runId, String type, Map<String, Object> data) {
        RunStreamEvent event;
        List<Subscriber> snapshot;
        synchronized (this) {
            Buffer buffer = runs.computeIfAbsent(runId, id -> new Buffer());
            event = new RunStreamEvent(buffer.nextSeq++, type, data == null ? Map.of() : data);
            buffer.history.add(event);
            snapshot = List.copyOf(buffer.subscribers);
            if ("run.finished".equals(type)) {
                buffer.finished = true;
                buffer.subscribers.clear();
                finishedAt.put(runId, System.currentTimeMillis());
                pruneFinished();
            }
        }
        for (Subscriber subscriber : snapshot) {
            subscriber.enqueue(event);
        }
    }

    /** 清理过期/超量的已完成 Run 缓冲；仅在 run.finished 与订阅时触发，不进入 token 级热路径。 */
    private void pruneFinished() {
        long now = System.currentTimeMillis();
        java.util.Iterator<Map.Entry<Long, Long>> it = finishedAt.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Long> entry = it.next();
            if (now - entry.getValue() <= FINISHED_TTL_MILLIS && finishedAt.size() <= MAX_FINISHED_RUNS) {
                break;
            }
            it.remove();
            runs.remove(entry.getKey());
        }
    }

    public RunSubscription subscribe(long runId, long afterSeq, Consumer<RunStreamEvent> listener) {
        Subscriber subscriber = new Subscriber(listener, afterSeq);
        List<RunStreamEvent> replay;
        synchronized (this) {
            pruneFinished();
            Buffer buffer = runs.computeIfAbsent(runId, id -> new Buffer());
            replay = buffer.history.stream().filter(e -> e.seq() > afterSeq).toList();
            if (!buffer.finished) {
                buffer.subscribers.add(subscriber);
            }
        }
        // 先入队历史事件（期间到达的实时事件同样只入队），再开始排空，保证按 seq 顺序且无并发回调
        for (RunStreamEvent event : replay) {
            subscriber.enqueue(event);
        }
        subscriber.start();
        return () -> {
            subscriber.close();
            synchronized (this) {
                Buffer buffer = runs.get(runId);
                if (buffer != null) {
                    buffer.subscribers.remove(subscriber);
                }
            }
        };
    }
}
