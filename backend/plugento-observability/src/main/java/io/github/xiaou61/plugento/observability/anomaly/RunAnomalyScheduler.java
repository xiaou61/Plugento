package io.github.xiaou61.plugento.observability.anomaly;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 运行异常巡检定时调度（ADR-0089）：固定周期扫描，首轮部署可由管理端手动回填。 */
@Component
public class RunAnomalyScheduler implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RunAnomalyScheduler.class);

    private final RunAnomalyScanner scanner;
    private final ObservabilityScanProperties properties;
    private volatile boolean running = true;
    private Thread schedulerThread;

    public RunAnomalyScheduler(RunAnomalyScanner scanner, ObservabilityScanProperties properties) {
        this.scanner = scanner;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        schedulerThread = Thread.ofVirtual().name("plugento-run-anomaly-scan").start(() -> {
            long intervalMillis = Math.max(1000L, properties.getAnomalyScanInterval().toMillis());
            while (running) {
                try {
                    Thread.sleep(intervalMillis);
                    scanner.scanScheduled();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (RuntimeException e) {
                    log.warn("运行异常定时扫描失败：{}", e.getMessage());
                }
            }
        });
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (schedulerThread != null) {
            schedulerThread.interrupt();
        }
    }
}
