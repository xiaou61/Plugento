package io.github.xiaou61.plugento.kernel.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConfirmationGateTest {

    @Test
    @DisplayName("不同 Run 的同一步骤序号互不覆盖，按 runId 精确答复与拒绝")
    void isolatesRunsWithSameStepId() {
        ConfirmationGate gate = new ConfirmationGate();
        CompletableFuture<Boolean> first = gate.await(1L, 0L, "tool", "{}");
        CompletableFuture<Boolean> second = gate.await(2L, 0L, "tool", "{}");

        assertThat(gate.decide(1L, 0L, true)).isTrue();
        assertThat(first).isCompletedWithValue(true);
        assertThat(second).isNotDone();

        gate.rejectAllForRun(2L);
        assertThat(second).isCompletedWithValue(false);
        assertThat(gate.decide(2L, 0L, true)).isFalse();
    }

    @Test
    @DisplayName("同一 Run 同一步骤重复等待时旧等待以拒绝结束")
    void replacesDuplicatePendingWithRejection() {
        ConfirmationGate gate = new ConfirmationGate();
        CompletableFuture<Boolean> old = gate.await(1L, 3L, "tool", "{}");
        CompletableFuture<Boolean> latest = gate.await(1L, 3L, "tool", "{}");

        assertThat(old).isCompletedWithValue(false);
        assertThat(latest).isNotDone();
        assertThat(gate.decide(1L, 3L, true)).isTrue();
        assertThat(latest).isCompletedWithValue(true);
    }
}
