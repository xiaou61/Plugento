package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentRow;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 知识文档索引 worker：有界单线程轮询 PENDING 文档（上传唤醒 + 2 秒兜底），重启后自然恢复未完成索引。 */
@Component
public class KnowledgeIndexWorker {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexWorker.class);

    private final KnowledgeService knowledgeService;
    private final IndexSignal signal;
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();
    private volatile boolean running;
    private Thread thread;

    public KnowledgeIndexWorker(KnowledgeService knowledgeService, IndexSignal signal) {
        this.knowledgeService = knowledgeService;
        this.signal = signal;
    }

    @PostConstruct
    void start() {
        running = true;
        thread = Thread.ofPlatform().daemon().name("knowledge-index-worker").start(this::loop);
    }

    @PreDestroy
    void stop() {
        running = false;
        signal.wake();
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void loop() {
        while (running) {
            boolean didWork;
            try {
                didWork = drainOnce();
            } catch (RuntimeException e) {
                log.warn("知识索引 worker 轮询失败：{}", e.getMessage());
                didWork = false;
            }
            if (!didWork) {
                try {
                    signal.await(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private boolean drainOnce() {
        List<KnowledgeDocumentRow> unfinished;
        try {
            unfinished = knowledgeService.listUnfinishedDocuments();
        } catch (RuntimeException e) {
            return false;
        }
        boolean worked = false;
        for (KnowledgeDocumentRow doc : unfinished) {
            if (!running) {
                break;
            }
            if (doc.id == null || !inFlight.add(doc.id)) {
                continue;
            }
            try {
                if (knowledgeService.processIndexJob(doc.workspaceId, doc.id)) {
                    worked = true;
                }
            } finally {
                inFlight.remove(doc.id);
            }
        }
        return worked;
    }
}
