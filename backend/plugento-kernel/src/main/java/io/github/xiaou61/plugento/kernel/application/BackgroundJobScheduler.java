package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.cluster.ClusterLock;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 通用后台任务调度器（ADR-0091）：固定间隔认领到期 PENDING 任务并执行已注册的 BackgroundJobHandler。 */
@Component
public class BackgroundJobScheduler implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BackgroundJobScheduler.class);
    private static final int BATCH = 20;

    private final BackgroundJobService jobService;
    private final ClusterLock clusterLock;
    private final long pollIntervalMs;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "plugento-background-jobs");
        thread.setDaemon(true);
        return thread;
    });

    public BackgroundJobScheduler(BackgroundJobService jobService, ClusterLock clusterLock,
            @Value("${plugento.background-jobs.poll-interval-ms:15000}") long pollIntervalMs) {
        this.jobService = jobService;
        this.clusterLock = clusterLock;
        this.pollIntervalMs = pollIntervalMs;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (pollIntervalMs <= 0) {
            return;
        }
        executor.scheduleWithFixedDelay(this::tick, pollIntervalMs, pollIntervalMs, TimeUnit.MILLISECONDS);
    }

    private void tick() {
        ClusterLock.Lease lease = clusterLock.tryLock("background-jobs:tick", 30_000L);
        if (lease == null) {
            return; // 其他实例正在执行本轮到期认领
        }
        try (lease) {
            jobService.executeDue(BATCH);
        } catch (RuntimeException e) {
            log.warn("后台任务调度轮询失败：{}", e.getMessage());
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
