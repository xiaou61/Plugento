package io.github.xiaou61.plugento.knowledge;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 文档源定时同步与检索日志清理 worker（每 30 秒检查一次到期的定时来源）。 */
@Component
public class KnowledgeSyncWorker {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSyncWorker.class);

    private final KnowledgeService knowledgeService;
    private volatile boolean running;
    private Thread thread;

    public KnowledgeSyncWorker(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    @PostConstruct
    void start() {
        running = true;
        thread = Thread.ofPlatform().daemon().name("knowledge-sync-worker").start(this::loop);
    }

    @PreDestroy
    void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void loop() {
        while (running) {
            try {
                knowledgeService.syncDueSources();
                knowledgeService.purgeOldRetrievalLogs();
            } catch (RuntimeException e) {
                log.warn("知识文档源定时同步失败：{}", e.getMessage());
            }
            try {
                Thread.sleep(30_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }
}
