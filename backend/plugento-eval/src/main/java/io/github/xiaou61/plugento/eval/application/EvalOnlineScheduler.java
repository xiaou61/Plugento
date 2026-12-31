package io.github.xiaou61.plugento.eval.application;

import io.github.xiaou61.plugento.eval.config.EvalOnlineProperties;
import io.github.xiaou61.plugento.kernel.api.eval.EvalApi;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 在线抽样评测定时调度（ADR-0106）：固定周期对已完成的生产 Run 抽样并跑 LLM Judge，未启用配置的工作区零行为。 */
@Component
public class EvalOnlineScheduler implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalOnlineScheduler.class);

    private final EvalService evalService;
    private final EvalOnlineProperties properties;
    private volatile boolean running = true;
    private Thread schedulerThread;

    public EvalOnlineScheduler(EvalService evalService, EvalOnlineProperties properties) {
        this.evalService = evalService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        schedulerThread = Thread.ofVirtual().name("plugento-eval-online-scan").start(() -> {
            long intervalMillis = Math.max(1000L, properties.getOnlineScanInterval().toMillis());
            while (running) {
                try {
                    Thread.sleep(intervalMillis);
                    EvalApi.OnlineScanResult result = evalService.scanOnlineScheduled();
                    if (result.sampled() > 0 || result.judged() > 0) {
                        log.info("在线抽样评测定时扫描完成：抽样 {}，判定 {}，低分 {}",
                                result.sampled(), result.judged(), result.flagged());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (RuntimeException e) {
                    log.warn("在线抽样评测定时扫描失败：{}", e.getMessage());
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
