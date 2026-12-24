package io.github.xiaou61.plugento.kernel.event;

import io.github.xiaou61.plugento.kernel.api.chat.SessionEventView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionPresenceView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionStreamEvent;
import io.github.xiaou61.plugento.kernel.api.chat.SessionSubscription;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import org.springframework.stereotype.Component;

/**
 * 会话级实时通道（ADR-0034 Phase B，JVM 内存态、单实例前提）：
 * <ul>
 *   <li>按 sessionId 分区的会话锁：回放加载 + 订阅注册与事件广播串行，回放/实时按 sessionEventId 去重，不丢不重；</li>
 *   <li>每个订阅者有独立的有序投递队列，历史/实时/在场帧由同一 drain 循环串行回调，慢订阅不阻塞广播；</li>
 *   <li>连接即在场、断开即离开（不落库）；{@code presence.updated} 带人数与前 5 个去重显示名；</li>
 *   <li>移除成员（{@link #evictUser}）或删除会话（{@link #closeSession}）时向被断开的订阅者投递
 *       {@code closed} 帧（丢弃尚未投递的积压帧），由 Web 层结束 SSE 响应。</li>
 * </ul>
 */
@Component
public class SessionEventHub {

    private static final int MAX_PRESENCE_NAMES = 5;

    private record Pending(SessionStreamEvent frame, boolean terminal) {}

    private static final class Subscriber {
        final long userId;
        final String displayName;
        final Consumer<SessionStreamEvent> listener;
        final Set<Long> seenEventIds = new HashSet<>();
        final TreeMap<Long, Pending> pending = new TreeMap<>();
        final Object lock = new Object();
        long nextKey = 1;
        boolean ready;
        boolean draining;
        boolean closing;
        boolean closed;

        private Subscriber(long userId, String displayName, Consumer<SessionStreamEvent> listener) {
            this.userId = userId;
            this.displayName = displayName;
            this.listener = listener;
        }

        /** 回放历史事件入队（调用方已持有会话锁，随后才加入订阅列表，保证先于实时事件投递）。 */
        void seed(SessionEventView event) {
            if (event == null || event.id() <= 0 || !seenEventIds.add(event.id())) {
                return;
            }
            pending.put(nextKey++, new Pending(new SessionStreamEvent(
                    SessionStreamEvent.TYPE_EVENT, event.id(), event), false));
        }

        void enqueueEvent(SessionEventView event) {
            if (event == null || event.id() <= 0) {
                return;
            }
            synchronized (lock) {
                if (closing || closed || !seenEventIds.add(event.id())) {
                    return;
                }
                pending.put(nextKey++, new Pending(new SessionStreamEvent(
                        SessionStreamEvent.TYPE_EVENT, event.id(), event), false));
            }
            drain();
        }

        void enqueuePresence(SessionPresenceView presence) {
            synchronized (lock) {
                if (closing || closed) {
                    return;
                }
                pending.put(nextKey++, new Pending(new SessionStreamEvent(
                        SessionStreamEvent.TYPE_PRESENCE, null, presence), false));
            }
            drain();
        }

        void start() {
            synchronized (lock) {
                ready = true;
            }
            drain();
        }

        /** 服务端断开：丢弃尚未投递的积压帧，排入终态 closed 帧。 */
        void terminate() {
            synchronized (lock) {
                if (closed || closing) {
                    return;
                }
                closing = true;
                pending.clear();
                pending.put(nextKey++, new Pending(
                        new SessionStreamEvent(SessionStreamEvent.TYPE_CLOSED, null, null), true));
            }
            drain();
        }

        /** 客户端断开（连接关闭/超时/出错）：静默关闭，不再回调监听者。 */
        void dispose() {
            synchronized (lock) {
                closing = true;
                closed = true;
                pending.clear();
            }
        }

        private void drain() {
            synchronized (lock) {
                if (draining || !ready) {
                    return;
                }
                draining = true;
            }
            while (true) {
                Pending next;
                synchronized (lock) {
                    if (closed) {
                        pending.clear();
                        draining = false;
                        return;
                    }
                    Map.Entry<Long, Pending> entry = pending.pollFirstEntry();
                    if (entry == null) {
                        draining = false;
                        return;
                    }
                    next = entry.getValue();
                    if (next.terminal()) {
                        closed = true;
                        pending.clear();
                    }
                }
                try {
                    listener.accept(next.frame());
                } catch (RuntimeException ignored) {
                    // 单个订阅者失败不影响后续事件与其它订阅者
                }
                if (next.terminal()) {
                    synchronized (lock) {
                        draining = false;
                    }
                    return;
                }
            }
        }
    }

    private static final class SessionState {
        final Object lock = new Object();
        final List<Subscriber> subscribers = new ArrayList<>();
    }

    private final Map<Long, SessionState> sessions = new ConcurrentHashMap<>();

    /**
     * 订阅会话事件流：在会话锁内加载回放并注册订阅者（与 {@link #publish} 串行），再开始投递；
     * 注册完成后向所有订阅者广播一次在场。返回的句柄关闭即断开连接并离开在场。
     */
    public SessionSubscription subscribe(long sessionId, long userId, String displayName, long afterId,
            LongFunction<List<SessionEventView>> replayLoader, Consumer<SessionStreamEvent> listener) {
        Subscriber subscriber = new Subscriber(userId, displayName, listener);
        SessionState state = sessions.computeIfAbsent(sessionId, id -> new SessionState());
        synchronized (state.lock) {
            List<SessionEventView> replay = replayLoader == null ? List.of() : replayLoader.apply(sessionId);
            if (replay != null) {
                for (SessionEventView event : replay) {
                    if (event != null && event.id() > afterId) {
                        subscriber.seed(event);
                    }
                }
            }
            state.subscribers.add(subscriber);
        }
        subscriber.start();
        broadcastPresence(sessionId);
        return () -> unsubscribe(sessionId, state, subscriber);
    }

    /** 已持久化事件广播（落库后调用）：仅投递给订阅者快照，不在会话锁内回调。 */
    public void publish(long sessionId, SessionEventView event) {
        if (event == null || event.id() <= 0) {
            return;
        }
        SessionState state = sessions.get(sessionId);
        if (state == null) {
            return;
        }
        List<Subscriber> targets;
        synchronized (state.lock) {
            if (state.subscribers.isEmpty()) {
                return;
            }
            targets = List.copyOf(state.subscribers);
        }
        for (Subscriber target : targets) {
            target.enqueueEvent(event);
        }
    }

    /** 当前在场快照：连接数 + 前 5 个去重显示名。 */
    public SessionPresenceView presence(long sessionId) {
        SessionState state = sessions.get(sessionId);
        if (state == null) {
            return new SessionPresenceView(0, List.of());
        }
        synchronized (state.lock) {
            return presenceLocked(state);
        }
    }

    /** 移除成员的连接：关闭该用户在本会话的全部订阅并广播在场（ADR-0034 移除即时生效）。 */
    public void evictUser(long sessionId, long userId) {
        SessionState state = sessions.get(sessionId);
        if (state == null) {
            return;
        }
        List<Subscriber> evicted = new ArrayList<>();
        synchronized (state.lock) {
            state.subscribers.removeIf(subscriber -> {
                if (subscriber.userId == userId) {
                    evicted.add(subscriber);
                    return true;
                }
                return false;
            });
        }
        if (evicted.isEmpty()) {
            return;
        }
        for (Subscriber subscriber : evicted) {
            subscriber.terminate();
        }
        broadcastPresence(sessionId);
    }

    /** 会话删除：关闭全部订阅并清理内存态。 */
    public void closeSession(long sessionId) {
        SessionState state = sessions.remove(sessionId);
        if (state == null) {
            return;
        }
        List<Subscriber> all;
        synchronized (state.lock) {
            all = List.copyOf(state.subscribers);
            state.subscribers.clear();
        }
        for (Subscriber subscriber : all) {
            subscriber.terminate();
        }
    }

    private void unsubscribe(long sessionId, SessionState state, Subscriber subscriber) {
        boolean removed;
        synchronized (state.lock) {
            removed = state.subscribers.remove(subscriber);
        }
        subscriber.dispose();
        if (removed) {
            broadcastPresence(sessionId);
        }
    }

    private void broadcastPresence(long sessionId) {
        SessionState state = sessions.get(sessionId);
        if (state == null) {
            return;
        }
        List<Subscriber> targets;
        SessionPresenceView snapshot;
        synchronized (state.lock) {
            if (state.subscribers.isEmpty()) {
                return;
            }
            targets = List.copyOf(state.subscribers);
            snapshot = presenceLocked(state);
        }
        for (Subscriber target : targets) {
            target.enqueuePresence(snapshot);
        }
    }

    private static SessionPresenceView presenceLocked(SessionState state) {
        if (state.subscribers.isEmpty()) {
            return new SessionPresenceView(0, List.of());
        }
        Set<String> names = new LinkedHashSet<>();
        for (Subscriber subscriber : state.subscribers) {
            String name = subscriber.displayName;
            if (name != null && !name.isBlank()) {
                names.add(name);
            }
            if (names.size() >= MAX_PRESENCE_NAMES) {
                break;
            }
        }
        return new SessionPresenceView(state.subscribers.size(), List.copyOf(names));
    }
}
