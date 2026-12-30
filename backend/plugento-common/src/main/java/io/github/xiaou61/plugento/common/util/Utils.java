package io.github.xiaou61.plugento.common.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.ObjectMapper;

/**
 * 全仓统一工具类（ADR-0073，plugento-common）：时间/日期、文本与 CSV、数字解析、摘要与 HMAC 签名、JSON、错误消息与 Token 估算。
 * 业务模块直接复用这里的静态方法，不再各自复制 truncate / 日期格式化 / CSV 转义 / 摘要等小工具；
 * 有状态的审计差异采集（AuditChanges）不属于静态工具，仍单独保留。
 */
public final class Utils {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter FILE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Utils() {}

    // ---------- 时间 ----------

    /** 格式化本地时间为 yyyy-MM-dd HH:mm:ss（提示词内置变量 datetime 口径）。 */
    public static String formatDateTime(LocalDateTime time) {
        return time == null ? "" : time.format(DATE_TIME);
    }

    /** 当前本地时间文本 yyyy-MM-dd HH:mm:ss（与 formatDateTime 同口径）。 */
    public static String nowDateTimeText() {
        return formatDateTime(LocalDateTime.now());
    }

    /** 文件名时间戳：UTC yyyyMMdd-HHmmss（如审计导出 audit-logs-&lt;stamp&gt;.xlsx）。 */
    public static String formatStampUtc(Instant time) {
        return time == null ? "" : FILE_STAMP.format(time);
    }

    /**
     * 解析时间边界：支持 ISO-8601 时刻（2026-12-30T08:00:00Z）与日期 yyyy-MM-dd（UTC）。
     * endExclusive=false 取当日零点（闭区间起点），true 取次日零点（开区间终点）；空值返回 null，非法抛 IllegalArgumentException。
     */
    public static Instant parseTimeBound(String value, boolean endExclusive, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException ignored) {
            try {
                LocalDate date = LocalDate.parse(text);
                return (endExclusive ? date.plusDays(1) : date).atStartOfDay(ZoneOffset.UTC).toInstant();
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(field + " 时间格式不合法（支持 ISO-8601 时刻或 yyyy-MM-dd）");
            }
        }
    }

    // ---------- 文本 ----------

    /** 截断到不超过 max 字符（不劈开代理对）；null 或 max<=0 返回空串。 */
    public static String truncate(String value, int max) {
        if (value == null || max <= 0) {
            return "";
        }
        if (value.length() <= max) {
            return value;
        }
        int end = max;
        if (Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }

    /** 截断但保留 null（null 返回 null），用于可空列/错误信息。 */
    public static String truncateOrNull(String value, int max) {
        if (value == null) {
            return null;
        }
        return truncate(value, max);
    }

    /** 单行化截断：换行折叠为空格并 trim，超长时截断并追加省略号；null 返回空串（渠道卡片/上下文片段用）。 */
    public static String oneLine(String value, int max) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replaceAll("[\\r\\n]+", " ").trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max) + "…";
    }

    /** trim 后为空则返回 null。 */
    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 必填文本：trim 后非空且不超过 maxLength，否则抛 IllegalArgumentException。 */
    public static String requireText(String value, String field, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty() || text.length() > maxLength) {
            throw new IllegalArgumentException(field + " 不能为空且不超过 " + maxLength + " 字符");
        }
        return text;
    }

    /** CSV 单元格：null 变空串；以 = + - @ Tab CR 开头前置单引号防公式注入；含逗号/引号/换行时双引号包裹并转义。 */
    public static String csvCell(String value) {
        if (value == null) {
            return "";
        }
        String text = value;
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            text = "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    // ---------- 数字 ----------

    public static Long parseLongOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---------- 摘要与签名 ----------

    public static String sha256Hex(String value) {
        return sha256Hex(value.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺少 SHA-256", e);
        }
    }

    /** 流式计算文件摘要，避免大产物整块读入内存。 */
    public static String sha256Hex(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = in.read(buf)) > 0) {
                    digest.update(buf, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺少 SHA-256", e);
        }
    }

    /** HMAC-SHA256 小写十六进制（出站 Webhook 签名等）。 */
    public static String hmacSha256Hex(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 计算失败", e);
        }
    }

    // ---------- JSON ----------

    public static ObjectMapper jsonMapper() {
        return MAPPER;
    }

    public static String stringify(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    /** 用于落库 JSON 列等容忍失败的场景：失败时返回给定兜底串。 */
    public static String stringifyOrFallback(Object value, String fallback) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            return fallback;
        }
    }

    // ---------- 错误 ----------

    /** 异常的可读消息：没有消息时退回异常类名。 */
    public static String errorMessage(Throwable error) {
        if (error == null) {
            return "未知错误";
        }
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    public static String errorMessage(Throwable error, int maxLength) {
        return truncate(errorMessage(error), maxLength);
    }

    // ---------- Token 估算 ----------

    /** 保守的 token 估算：CJK 按 1 字≈1 token，ASCII 按 4 字符≈1 token（与历史裁剪口径一致）。 */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int ascii = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) < 128) {
                ascii++;
            } else {
                cjk++;
            }
        }
        return cjk + (ascii + 3) / 4;
    }

    /** 截断到不超过 maxTokens（含末尾省略号），保留文本开头。 */
    public static String truncateToTokens(String text, int maxTokens) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (maxTokens <= 0) {
            return "";
        }
        if (estimateTokens(text) <= maxTokens) {
            return text;
        }
        if (maxTokens == 1) {
            return "…";
        }
        int target = Math.max(1, maxTokens - 1);
        int lo = 0;
        int hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (estimateTokens(text.substring(0, mid)) <= target) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        if (lo > 0 && Character.isHighSurrogate(text.charAt(lo - 1))) {
            lo--;
        }
        return text.substring(0, lo) + "…";
    }
}
