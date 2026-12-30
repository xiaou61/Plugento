package io.github.xiaou61.plugento.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UtilsTest {

    @Test
    @DisplayName("文本：截断（含代理对与空值）、单行化、trimToNull、requireText")
    void textHelpers() {
        assertThat(Utils.truncate("abcdef", 3)).isEqualTo("abc");
        assertThat(Utils.truncate(null, 3)).isEmpty();
        assertThat(Utils.truncate("abc", 0)).isEmpty();
        assertThat(Utils.truncate("a\uD83D\uDE00b", 3)).isEqualTo("a\uD83D\uDE00");
        assertThat(Utils.truncateOrNull(null, 5)).isNull();
        assertThat(Utils.truncateOrNull("abcdef", 4)).isEqualTo("abcd");
        assertThat(Utils.oneLine(" a\r\nb\nc ", 10)).isEqualTo("a b c");
        assertThat(Utils.oneLine("abcdef", 3)).isEqualTo("abc…");
        assertThat(Utils.oneLine(null, 3)).isEmpty();
        assertThat(Utils.trimToNull("  ")).isNull();
        assertThat(Utils.trimToNull(" x ")).isEqualTo("x");
        assertThat(Utils.requireText(" 名称 ", "name", 10)).isEqualTo("名称");
        assertThatThrownBy(() -> Utils.requireText(" ", "name", 10))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("name 不能为空且不超过 10 字符");
        assertThatThrownBy(() -> Utils.requireText("123456", "name", 5))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("name 不能为空且不超过 5 字符");
    }

    @Test
    @DisplayName("CSV 单元格：公式注入防护与逗号/引号/换行转义")
    void csvCell() {
        assertThat(Utils.csvCell(null)).isEmpty();
        assertThat(Utils.csvCell("plain")).isEqualTo("plain");
        assertThat(Utils.csvCell("=1+1")).isEqualTo("'=1+1");
        assertThat(Utils.csvCell("@cmd")).isEqualTo("'@cmd");
        assertThat(Utils.csvCell("a,b")).isEqualTo("\"a,b\"");
        assertThat(Utils.csvCell("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(Utils.csvCell("line1\nline2")).isEqualTo("\"line1\nline2\"");
    }

    @Test
    @DisplayName("时间：格式化 datetime/文件时间戳，ISO-8601 与 yyyy-MM-dd 边界解析")
    void timeHelpers() {
        assertThat(Utils.formatDateTime(LocalDateTime.of(2026, 12, 30, 8, 5, 9)))
                .isEqualTo("2026-12-30 08:05:09");
        assertThat(Utils.formatDateTime(null)).isEmpty();
        assertThat(Utils.nowDateTimeText()).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
        assertThat(Utils.formatStampUtc(Instant.parse("2026-12-30T08:05:09Z"))).isEqualTo("20261230-080509");
        assertThat(Utils.formatStampUtc(null)).isEmpty();
        assertThat(Utils.parseTimeBound(null, false, "from")).isNull();
        assertThat(Utils.parseTimeBound("2026-12-30T08:00:00Z", false, "from"))
                .isEqualTo(Instant.parse("2026-12-30T08:00:00Z"));
        assertThat(Utils.parseTimeBound("2026-12-30", false, "from"))
                .isEqualTo(Instant.parse("2026-12-30T00:00:00Z"));
        assertThat(Utils.parseTimeBound("2026-12-30", true, "to"))
                .isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
        assertThatThrownBy(() -> Utils.parseTimeBound("not-a-date", false, "from"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("时间格式不合法");
    }

    @Test
    @DisplayName("数字解析与错误消息")
    void numbersAndErrors() {
        assertThat(Utils.parseLongOrNull(" 42 ")).isEqualTo(42L);
        assertThat(Utils.parseLongOrNull("abc")).isNull();
        assertThat(Utils.parseLongOrNull(null)).isNull();
        assertThat(Utils.errorMessage(null)).isEqualTo("未知错误");
        assertThat(Utils.errorMessage(new IllegalStateException())).isEqualTo("IllegalStateException");
        assertThat(Utils.errorMessage(new IllegalStateException("失败原因"))).isEqualTo("失败原因");
        assertThat(Utils.errorMessage(new IllegalStateException("123456"), 3)).isEqualTo("123");
    }

    @Test
    @DisplayName("摘要与 HMAC：SHA-256 标准向量与 RFC 4231 用例")
    void digestsAndHmac() {
        assertThat(Utils.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(Utils.hmacSha256Hex("Jefe", "what do ya want for nothing?"))
                .isEqualTo("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843");
    }

    @Test
    @DisplayName("JSON：序列化、兜底与共享 mapper")
    void jsonHelpers() throws Exception {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("k", "v");
        assertThat(Utils.stringify(value)).isEqualTo("{\"k\":\"v\"}");
        assertThat(Utils.jsonMapper().readTree(Utils.stringify(value)).path("k").asText()).isEqualTo("v");
        assertThat(Utils.stringifyOrFallback(value, "{}")).isEqualTo("{\"k\":\"v\"}");
        Object broken = new Object() {
            public String getBad() {
                throw new IllegalStateException("boom");
            }
        };
        assertThat(Utils.stringifyOrFallback(broken, "{}")).isEqualTo("{}");
        assertThatThrownBy(() -> Utils.stringify(broken)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Token 估算与按 token 截断")
    void tokenHelpers() {
        assertThat(Utils.estimateTokens("")).isZero();
        assertThat(Utils.estimateTokens("中文")).isEqualTo(2);
        assertThat(Utils.estimateTokens("abcdefgh")).isEqualTo(2);
        assertThat(Utils.truncateToTokens("abcdefgh", 10)).isEqualTo("abcdefgh");
        String cut = Utils.truncateToTokens("中".repeat(20), 5);
        assertThat(Utils.estimateTokens(cut)).isLessThanOrEqualTo(5);
        assertThat(cut).endsWith("…");
        assertThat(Utils.truncateToTokens("abc", 0)).isEmpty();
    }
}
