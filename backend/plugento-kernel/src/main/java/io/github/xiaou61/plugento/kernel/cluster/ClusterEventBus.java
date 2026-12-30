package io.github.xiaou61.plugento.kernel.cluster;

import io.github.xiaou61.plugento.common.util.Utils;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 多实例集群事件总线（rc.3）：配置 {@code plugento.cluster.redis-url} 后，会话级 SSE 事件经 Redis Pub/Sub
 * 跨实例广播（未配置时降级为进程内广播，即单实例行为）。接收方按 origin 忽略自己发出的消息，避免回环。
 */
@Component
public class ClusterEventBus {

    private static final Logger log = LoggerFactory.getLogger(ClusterEventBus.class);

    private final String redisUrl;
    private final String channel;
    private final String instanceId = UUID.randomUUID().toString();
    private volatile Consumer<ClusterEnvelope> handler;
    private RedisClient client;
    private StatefulRedisConnection<String, String> pubConnection;
    private StatefulRedisPubSubConnection<String, String> subConnection;

    public ClusterEventBus(@Value("${plugento.cluster.redis-url:}") String redisUrl,
            @Value("${plugento.cluster.channel:plugento:session-events}") String channel) {
        this.redisUrl = redisUrl;
        this.channel = channel == null || channel.isBlank() ? "plugento:session-events" : channel;
    }

    public boolean enabled() {
        return redisUrl != null && !redisUrl.isBlank();
    }

    public String instanceId() {
        return instanceId;
    }

    public void setHandler(Consumer<ClusterEnvelope> handler) {
        this.handler = handler;
    }

    @PostConstruct
    void start() {
        if (!enabled()) {
            return;
        }
        try {
            client = RedisClient.create(redisUrl);
            pubConnection = client.connect();
            subConnection = client.connectPubSub();
            subConnection.addListener(new RedisPubSubAdapter<String, String>() {
                @Override
                public void message(String channel, String message) {
                    onMessage(message);
                }
            });
            subConnection.sync().subscribe(channel);
            log.info("集群事件总线已启用（Redis Pub/Sub）：channel={} instance={}", channel, instanceId);
        } catch (RuntimeException e) {
            log.warn("连接集群 Redis 失败，降级为单实例会话事件广播：{}", e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        try {
            if (subConnection != null) {
                subConnection.close();
            }
        } catch (RuntimeException ignored) {
            // ignore
        }
        try {
            if (pubConnection != null) {
                pubConnection.close();
            }
        } catch (RuntimeException ignored) {
            // ignore
        }
        if (client != null) {
            client.shutdown();
        }
    }

    /** 发布一条集群事件（未启用/发布失败时安静降级，不影响本地投递）。 */
    public void publish(ClusterEnvelope envelope) {
        if (!enabled() || envelope == null || pubConnection == null || !pubConnection.isOpen()) {
            return;
        }
        try {
            pubConnection.sync().publish(channel, Utils.stringify(envelope));
        } catch (RuntimeException e) {
            log.debug("发布集群事件失败：{}", e.getMessage());
        }
    }

    private void onMessage(String message) {
        try {
            ClusterEnvelope envelope = Utils.jsonMapper().readValue(message, ClusterEnvelope.class);
            if (envelope == null || instanceId.equals(envelope.origin())) {
                return;
            }
            Consumer<ClusterEnvelope> consumer = handler;
            if (consumer != null) {
                consumer.accept(envelope);
            }
        } catch (Exception e) {
            log.debug("解析集群事件失败：{}", e.getMessage());
        }
    }
}
