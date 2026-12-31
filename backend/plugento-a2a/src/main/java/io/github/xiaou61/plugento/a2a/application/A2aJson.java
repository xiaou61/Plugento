package io.github.xiaou61.plugento.a2a.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A2A 协议 JSON 小工具：宽松取值 + RFC 8785 (JCS) 风格规范化（键字典序、无空白、忽略 null，
 * 顶层忽略 signatures 以匹配 Agent Card JWS 签名要求；数值仅支持整数与简单小数，ADR-0099）。
 */
public final class A2aJson {

    private A2aJson() {}

    public static Map<String, Object> map(Object value) {
        if (value instanceof Map<?, ?> raw) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                out.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return out;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object value) {
        if (value instanceof List<?> raw) {
            return (List<Object>) raw;
        }
        return null;
    }

    public static String text(Map<String, Object> map, String key) {
        if (map == null) {
            return null;
        }
        Object value = map.get(key);
        return value instanceof String s ? s : null;
    }

    public static String textOrEmpty(Map<String, Object> map, String key) {
        String value = text(map, key);
        return value == null ? "" : value;
    }

    public static Boolean bool(Map<String, Object> map, String key) {
        if (map == null) {
            return null;
        }
        Object value = map.get(key);
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof String s) {
            if ("true".equalsIgnoreCase(s.trim())) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(s.trim())) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    public static Long longValue(Map<String, Object> map, String key) {
        if (map == null) {
            return null;
        }
        Object value = map.get(key);
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public static Integer intValue(Object value) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** 去掉对象里的 null 值（可选字段不出现）。 */
    public static Map<String, Object> withoutNulls(Map<String, Object> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (map != null) {
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                if (entry.getValue() != null) {
                    out.put(entry.getKey(), entry.getValue());
                }
            }
        }
        return out;
    }

    /** 递归复制并去除 null 值（用于序列化前清理）。 */
    public static Object clean(Object value) {
        if (value instanceof Map<?, ?> raw) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                Object cleaned = clean(entry.getValue());
                if (cleaned != null) {
                    out.put(String.valueOf(entry.getKey()), cleaned);
                }
            }
            return out;
        }
        if (value instanceof List<?> raw) {
            List<Object> out = new ArrayList<>();
            for (Object item : raw) {
                out.add(clean(item));
            }
            return out;
        }
        return value;
    }

    public static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static byte[] decodeBase64Url(String value) {
        return Base64.getUrlDecoder().decode(value);
    }

    public static String decodeBase64UrlToString(String value) {
        return new String(decodeBase64Url(value), StandardCharsets.UTF_8);
    }

    /** RFC 8785 风格规范化：对象键按 UTF-16 码元排序、无空白、null 值省略；顶层忽略 signatures。 */
    public static String canonical(Object value) {
        StringBuilder out = new StringBuilder();
        writeCanonical(out, value, true);
        return out.toString();
    }

    private static void writeCanonical(StringBuilder out, Object value, boolean topLevel) {
        if (value == null) {
            out.append("null");
            return;
        }
        if (value instanceof Map<?, ?> raw) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (topLevel && "signatures".equals(key)) {
                    continue;
                }
                if (entry.getValue() == null) {
                    continue;
                }
                sorted.put(key, entry.getValue());
            }
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : sorted.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeString(out, entry.getKey());
                out.append(':');
                writeCanonical(out, entry.getValue(), false);
            }
            out.append('}');
            return;
        }
        if (value instanceof List<?> raw) {
            out.append('[');
            boolean first = true;
            for (Object item : raw) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeCanonical(out, item, false);
            }
            out.append(']');
            return;
        }
        if (value instanceof Boolean b) {
            out.append(b ? "true" : "false");
            return;
        }
        if (value instanceof Number n) {
            if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte
                    || n instanceof java.math.BigInteger) {
                out.append(n.longValue());
            } else {
                double d = n.doubleValue();
                if (d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) {
                    out.append((long) d);
                } else {
                    out.append(BigDecimal.valueOf(d).stripTrailingZeros().toPlainString());
                }
            }
            return;
        }
        writeString(out, String.valueOf(value));
    }

    private static void writeString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
