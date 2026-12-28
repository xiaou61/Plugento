package io.github.xiaou61.plugento.observability.trace;

import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 后台 Trace 消费线程：从 Redis Streams（或内存队列）批量拉取并写 MySQL 追踪库。 */
@Component
public class TraceWorker implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TraceWorker.class);

    private final TraceTransport transport;
    private final TraceStoreWriter writer;
    private final TraceJdbc traceJdbc;
    private final TraceProperties properties;
    private final AtomicLong writtenMessages = new AtomicLong();
    private final AtomicLong failedBatches = new AtomicLong();
    private volatile boolean running = true;
    private Thread workerThread;

    public TraceWorker(TraceTransport transport, TraceStoreWriter writer, TraceJdbc traceJdbc,
            TraceProperties properties) {
        this.transport = transport;
        this.writer = writer;
        this.traceJdbc = traceJdbc;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.isEnabled()) {
            return;
        }
        workerThread = Thread.ofVirtual().name("plugento-trace-worker").start(this::loop);
    }

    private void loop() {
        long nextReclaimAt = System.currentTimeMillis();
        List<TraceTransport.QueuedMessage> pending = List.of();
        int writeAttempts = 0;
        while (running) {
            try {
                if (pending.isEmpty() && System.currentTimeMillis() >= nextReclaimAt) {
                    try {
                        pending = new ArrayList<>(transport.reclaimPending());
                    } catch (RuntimeException e) {
                        log.debug("trace pending 接管失败：{}", e.getMessage());
                    }
                    nextReclaimAt = System.currentTimeMillis()
                            + Math.max(1000L, properties.getPendingReclaimIntervalMs());
                }
                if (!traceJdbc.available()) {
                    Thread.sleep(500);
                    continue;
                }
                if (pending.isEmpty()) {
                    pending = transport.poll(properties.getBatchSize(), properties.getPollTimeoutMs());
                    if (pending.isEmpty()) {
                        continue;
                    }
                }
                List<String> payloads = pending.stream().map(TraceTransport.QueuedMessage::payload).toList();
                writer.writeBatch(payloads);
                transport.ack(pending);
                writtenMessages.addAndGet(pending.size());
                pending = List.of();
                writeAttempts = 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException e) {
                failedBatches.incrementAndGet();
                writeAttempts++;
                if (!pending.isEmpty() && writeAttempts >= properties.getMaxWriteRetries()) {
                    // 毒丸批次不能无限重试占住队列：达到上限后确认丢弃，后续批次继续消费
                    log.error("Trace 批量写入连续失败 {} 次，丢弃本批 {} 条消息：{}",
                            writeAttempts, pending.size(), e.getMessage());
                    try {
                        transport.ack(pending);
                    } catch (RuntimeException ackError) {
                        log.debug("Trace 毒丸批次 ack 失败：{}", ackError.getMessage());
                    }
                    pending = List.of();
                    writeAttempts = 0;
                } else {
                    log.warn("Trace 批量写入失败，1s 后重试（第 {}/{} 次）：{}",
                            writeAttempts, properties.getMaxWriteRetries(), e.getMessage());
                }
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    public long writtenMessages() {
        return writtenMessages.get();
    }

    public long failedBatches() {
        return failedBatches.get();
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (workerThread != null) {
            workerThread.interrupt();
        }
    }
}
