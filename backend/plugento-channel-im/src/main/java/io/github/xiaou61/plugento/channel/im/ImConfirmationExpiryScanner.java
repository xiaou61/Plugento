package io.github.xiaou61.plugento.channel.im;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 钉钉 / 飞书文本确认过期扫描：超时未确认的待确认项自动按拒绝处理并通知用户。 */
@Component
public class ImConfirmationExpiryScanner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ImConfirmationExpiryScanner.class);

    private final ImChannelService channelService;
    private final long scanIntervalSeconds;
    private volatile boolean running = true;
    private Thread thread;

    public ImConfirmationExpiryScanner(ImChannelService channelService,
            @Value("${plugento.im-channel.expiry-scan-seconds:15}") long scanIntervalSeconds) {
        this.channelService = channelService;
        this.scanIntervalSeconds = Math.max(1, scanIntervalSeconds);
    }

    @Override
    public void run(ApplicationArguments args) {
        thread = Thread.ofVirtual().name("plugento-im-confirm-expiry").start(() -> {
            while (running) {
                try {
                    Thread.sleep(scanIntervalSeconds * 1000L);
                    channelService.expirePending(Instant.now());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (RuntimeException e) {
                    log.warn("IM 渠道确认过期扫描失败：{}", e.getMessage());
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
