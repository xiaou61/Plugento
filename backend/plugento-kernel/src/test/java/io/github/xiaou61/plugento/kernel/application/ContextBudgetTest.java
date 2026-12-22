package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.common.util.TokenEstimates;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContextBudgetTest {

    @Test
    @DisplayName("按 context_window 80% 丢弃最旧历史，保留系统提示与最新消息")
    void dropsOldestHistoryAndKeepsNewest() {
        List<ChatMessage> history = new ArrayList<>();
        history.add(new ChatMessage("user", "旧问题".repeat(500)));
        history.add(new ChatMessage("assistant", "旧回答".repeat(500)));
        history.add(new ChatMessage("user", "最新问题"));
        ContextBudget.Fit fit = ContextBudget.fitHistory(history, "你是助手", List.of(), 1024);
        assertThat(fit.contextWindow()).isEqualTo(1024);
        assertThat(fit.history()).extracting(ChatMessage::content).containsExactly("最新问题");
        assertThat(fit.droppedMessages()).isEqualTo(2);
    }

    @Test
    @DisplayName("最新消息自身超预算时截断，不丢弃")
    void truncatesOverlongNewestMessage() {
        String huge = "问".repeat(2000);
        ContextBudget.Fit fit = ContextBudget.fitHistory(
                List.of(new ChatMessage("user", huge)), "你是助手", List.of(), 1024);
        assertThat(fit.history()).hasSize(1);
        assertThat(fit.history().get(0).content()).isNotEqualTo(huge);
        assertThat(TokenEstimates.estimate(fit.history().get(0).content()))
                .isLessThanOrEqualTo(819)
                .isLessThan(TokenEstimates.estimate(huge));
    }

    @Test
    @DisplayName("TokenEstimates 对 CJK 与 ASCII 使用保守估算并可截断")
    void tokenEstimates() {
        assertThat(TokenEstimates.estimate("abcd")).isEqualTo(1);
        assertThat(TokenEstimates.estimate("你好")).isEqualTo(2);
        String truncated = TokenEstimates.truncateToTokens("abcdabcdabcdabcd", 2);
        assertThat(truncated).endsWith("…");
        assertThat(TokenEstimates.estimate(truncated)).isLessThanOrEqualTo(2);
    }
}
