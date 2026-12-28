package io.github.xiaou61.plugento.eval.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvalServiceTest {

    @Test
    @DisplayName("评测匹配：CONTAINS 忽略大小写、EXACT 去首尾空白、REGEX 支持 DOTALL")
    void matchesModes() {
        assertThat(EvalService.matches("opensandbox-ok 4", "OK 4", "CONTAINS")).isTrue();
        assertThat(EvalService.matches("abc", "ABC", "EXACT")).isFalse();
        assertThat(EvalService.matches("  abc  ", "abc", "EXACT")).isTrue();
        assertThat(EvalService.matches("订单号 A-12345 完成", "A-\\d{5}", "REGEX")).isTrue();
        assertThat(EvalService.matches("line1\nline2", "line1.*line2", "REGEX")).isTrue();
    }
}
