package io.github.xiaou61.plugento.observability.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TraceWorkerPoisonBatchTest {

    @Test
    @DisplayName("TraceWorker 毒丸批次达到最大重试次数后 ack 丢弃并继续消费后续批次")
    void dropsPoisonBatchAfterMaxRetries() throws Exception {
        TraceProperties properties = new TraceProperties();
        properties.setEnabled(true);
        properties.setMaxWriteRetries(2);
        properties.setBatchSize(10);
        properties.setPollTimeoutMs(10);
        TraceJdbc traceJdbc = mock(TraceJdbc.class);
        when(traceJdbc.available()).thenReturn(true);
        TraceStoreWriter writer = mock(TraceStoreWriter.class);
        doThrow(new IllegalArgumentException("poison payload")).when(writer).writeBatch(anyList());

        AtomicInteger polls = new AtomicInteger();
        AtomicInteger acks = new AtomicInteger();
        TraceTransport transport = new TraceTransport() {
            @Override
            public boolean publish(String envelopeJson) {
                return true;
            }

            @Override
            public List<QueuedMessage> poll(int max, long timeoutMs) {
                if (polls.getAndIncrement() == 0) {
                    return List.of(new QueuedMessage("p-1", "{\"bad\":true}"));
                }
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return List.of();
            }

            @Override
            public void ack(List<QueuedMessage> messages) {
                acks.addAndGet(messages.size());
            }
        };

        TraceWorker worker = new TraceWorker(transport, writer, traceJdbc, properties);
        worker.run(null);
        try {
            long deadline = System.currentTimeMillis() + 5_000;
            while ((acks.get() == 0 || polls.get() < 2) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertThat(acks.get()).isEqualTo(1);
            assertThat(worker.failedBatches()).isEqualTo(2);
            assertThat(polls.get()).isGreaterThanOrEqualTo(2);
        } finally {
            worker.stop();
        }
    }
}
