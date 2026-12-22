package io.github.xiaou61.plugento.channel.wecom;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 企业微信互动确认过期扫描：超时未确认的待确认项自动按拒绝处理并通知用户。 */
@Component
@ConditionalOnProperty(prefix = "plugento.wecom-channel", name = "enabled", havingValue = "true")
public class WeComConfirmationExpiryScanner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WeComConfirmationExpiryScanner.class);

    private final WeComChannelService channelService;
    private final long scanIntervalSeconds;
    private volatile boolean running = true;
    private Thread thread;

    public WeComConfirmationExpiryScanner(WeComChannelService channelService,
            @Value("${plugento.wecom-channel.expiry-scan-seconds:15}") long scanIntervalSeconds) {
        this.channelService = channelService;
        this.scanIntervalSeconds = Math.max(1, scanIntervalSeconds);
    }

    @Override
    public void run(ApplicationArguments args) {
        thread = Thread.ofVirtual().name("plugento-wecom-confirm-expiry").start(() -> {
            while (running) {
                try {
                    Thread.sleep(scanIntervalSeconds * 1000L);
                    channelService.expirePending(Instant.now());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (RuntimeException e) {
                    log.warn("企业微信确认过期扫描失败：{}", e.getMessage());
                }
            }
        });
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }
}
