package io.github.xiaou61.plugento.web;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 网页嵌入来源校验（ADR-0085）：allowedOrigins 为空表示仅同源；
 * 非空时允许同源请求或 Origin 精确命中白名单（按 scheme://host[:port] 规范化）。
 */
public final class EmbedOriginPolicy {

    private EmbedOriginPolicy() {}

    /** 校验并规范化来源白名单：只接受 http/https 源（无路径/查询/用户信息），最多 20 条。 */
    public static List<String> normalizeOrigins(List<String> origins) {
        List<String> out = new ArrayList<>();
        if (origins == null) {
            return out;
        }
        for (String raw : origins) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String normalized = normalizeOrigin(raw);
            if (normalized == null) {
                throw new IllegalArgumentException("来源域名不合法：" + raw.trim() + "（格式如 https://example.com）");
            }
            if (!out.contains(normalized)) {
                out.add(normalized);
            }
            if (out.size() > 20) {
                throw new IllegalArgumentException("允许的来源域名最多 20 个");
            }
        }
        return out;
    }

    /** 把 Origin/URL 规范化为 scheme://host[:port]；非法或非 http(s) 返回 null。 */
    public static String normalizeOrigin(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.isEmpty() || text.length() > 300) {
            return null;
        }
        try {
            URI uri = URI.create(text);
            String scheme = uri.getScheme();
            if (scheme == null) {
                return null;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                return null;
            }
            String host = uri.getHost();
            if (host == null || host.isBlank() || uri.getRawUserInfo() != null) {
                return null;
            }
            String path = uri.getRawPath();
            if (path != null && !path.isEmpty() && !"/".equals(path)) {
                return null;
            }
            if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return null;
            }
            int port = uri.getPort();
            StringBuilder builder = new StringBuilder(scheme).append("://").append(host.toLowerCase(Locale.ROOT));
            if (port > 0) {
                builder.append(':').append(port);
            }
            return builder.toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 取 URL 的来源（scheme://authority），用于 Referer 回退校验。 */
    public static String originOfUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            if (scheme == null) {
                return null;
            }
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                return null;
            }
            int port = uri.getPort();
            StringBuilder builder = new StringBuilder(scheme.toLowerCase(Locale.ROOT)).append("://")
                    .append(host.toLowerCase(Locale.ROOT));
            if (port > 0) {
                builder.append(':').append(port);
            }
            return builder.toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 请求来源是否被允许：同源（authority 相同）或命中白名单；白名单为空时仅同源。 */
    public static boolean isAllowed(String origin, List<String> allowedOrigins, String requestAuthority) {
        String normalized = normalizeOrigin(origin);
        if (normalized == null) {
            return false;
        }
        String authority = normalized.substring(normalized.indexOf("://") + 3);
        if (requestAuthority != null && !requestAuthority.isBlank()
                && authority.equalsIgnoreCase(requestAuthority.trim())) {
            return true;
        }
        if (allowedOrigins != null) {
            for (String allowed : allowedOrigins) {
                String normalizedAllowed = normalizeOrigin(allowed);
                if (normalizedAllowed != null && normalizedAllowed.equalsIgnoreCase(normalized)) {
                    return true;
                }
            }
        }
        return false;
    }
}
