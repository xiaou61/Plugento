package io.github.xiaou61.plugento.kernel.cluster;

import io.lettuce.core.RedisClient;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import jakarta.annotation.PreDestroy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 会话分布式锁（rc.3）：配置 {@code plugento.cluster.redis-url} 后，对同一会话的写操作跨实例互斥
 * （Redis SET NX PX + Lua 比对删除；同线程可重入）。未配置时退化为空操作，保持单实例 synchronized 语义。
 */
@Component
public class ClusterLock {

    private static final Logger log = LoggerFactory.getLogger(ClusterLock.class);
    private static final long TTL_MS = 30_000L;
    private static final long WAIT_MS = 10_000L;
    private static final String UNLOCK_SCRIPT =
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";
    private static final Lease NOOP = () -> {};

    @FunctionalInterface
    public interface Lease extends AutoCloseable {
        @Override
        void close();
    }

    private final RedisClient client;
    private final ThreadLocal<Map<Long, Integer>> holds = ThreadLocal.withInitial(HashMap::new);
    private volatile StatefulRedisConnection<String, String> connection;

    public ClusterLock(@Value("${plugento.cluster.redis-url:}") String redisUrl) {
        this.client = redisUrl == null || redisUrl.isBlank() ? null : RedisClient.create(redisUrl);
    }

    public boolean enabled() {
        return client != null;
    }

    /**
     * 非会话命名锁（ADR-0098，多实例定时调度互斥）：Redis 可用时 SET NX PX 抢占，抢不到返回 null；
     * 未配置 Redis（单实例）或 Redis 异常时返回空操作 Lease（放行，由数据库原子 claim 兜底）。
     */
    public Lease tryLock(String name, long ttlMs) {
        if (client == null) {
            return NOOP;
        }
        String key = "plugento:lock:" + name;
        String token = UUID.randomUUID().toString();
        try {
            String reply = connection().sync().set(key, token, SetArgs.Builder.nx().px(Math.max(1000L, ttlMs)));
            if (!"OK".equalsIgnoreCase(reply)) {
                return null;
            }
        } catch (RuntimeException e) {
            log.warn("获取命名分布式锁失败，按单实例放行（数据库 claim 兜底）：{}", e.getMessage());
            return NOOP;
        }
        return () -> releaseRedis(key, token);
    }

    public Lease acquire(long sessionId) {
        if (client == null) {
            return NOOP;
        }
        Map<Long, Integer> held = holds.get();
        int depth = held.getOrDefault(sessionId, 0);
        if (depth > 0) {
            held.put(sessionId, depth + 1);
            return () -> decrement(sessionId, true);
        }
        String key = "plugento:session-lock:" + sessionId;
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + WAIT_MS;
        boolean locked = false;
        while (System.currentTimeMillis() < deadline) {
            try {
                String reply = connection().sync().set(key, token, SetArgs.Builder.nx().px(TTL_MS));
                if ("OK".equalsIgnoreCase(reply)) {
                    locked = true;
                    break;
                }
            } catch (RuntimeException e) {
                log.debug("获取会话分布式锁失败（将重试）：{}", e.getMessage());
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (!locked) {
            throw new IllegalStateException("会话正被其他实例处理，请稍后重试");
        }
        held.put(sessionId, 1);
        return () -> {
            decrement(sessionId, false);
            releaseRedis(key, token);
        };
    }

    private void decrement(long sessionId, boolean reentrant) {
        Map<Long, Integer> held = holds.get();
        int depth = held.getOrDefault(sessionId, 0);
        if (reentrant) {
            if (depth <= 1) {
                held.remove(sessionId);
            } else {
                held.put(sessionId, depth - 1);
            }
            return;
        }
        held.remove(sessionId);
        if (held.isEmpty()) {
            holds.remove();
        }
    }

    private void releaseRedis(String key, String token) {
        try {
            connection().sync().eval(UNLOCK_SCRIPT, ScriptOutputType.INTEGER, new String[] {key}, token);
        } catch (RuntimeException e) {
            log.debug("释放会话分布式锁失败（将在 TTL 后自动过期）：{}", e.getMessage());
        }
    }

    private StatefulRedisConnection<String, String> connection() {
        StatefulRedisConnection<String, String> current = connection;
        if (current == null || !current.isOpen()) {
            synchronized (this) {
                if (connection == null || !connection.isOpen()) {
                    connection = client.connect();
                }
                current = connection;
            }
        }
        return current;
    }

    @PreDestroy
    void stop() {
        try {
            if (connection != null) {
                connection.close();
            }
        } catch (RuntimeException ignored) {
            // ignore
        }
        if (client != null) {
            client.shutdown();
        }
    }
}
