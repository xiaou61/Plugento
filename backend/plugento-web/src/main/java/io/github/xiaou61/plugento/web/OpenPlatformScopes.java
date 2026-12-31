package io.github.xiaou61.plugento.web;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 开放平台凭证（OAuth2 客户端访问令牌 / 应用级 API Key）的 scope 模型与路径授权（ADR-0085）。
 * scope 仅支持 chat / sessions / workflows / knowledge，admin 永不授予普通客户端；
 * 与路径/能力映射做最小权限判定，未命中映射的路径一律按 admin 处理（即拒绝）。
 */
public final class OpenPlatformScopes {

    public static final String CHAT = "chat";
    public static final String SESSIONS = "sessions";
    public static final String WORKFLOWS = "workflows";
    public static final String KNOWLEDGE = "knowledge";
    /** A2A v1.0 协议端点（ADR-0099）：/api/v1/a2a/** 与产物文件下载。 */
    public static final String A2A = "a2a";
    public static final String ADMIN = "admin";
    public static final List<String> ALLOWED = List.of(CHAT, SESSIONS, WORKFLOWS, KNOWLEDGE, A2A);

    private OpenPlatformScopes() {}

    /** 规范化 scope：小写去重、拒绝 admin/未知值；为空时取最小默认 chat。 */
    public static List<String> normalizeScopes(List<String> scopes) {
        List<String> out = new ArrayList<>();
        if (scopes != null) {
            for (String scope : scopes) {
                String value = scope == null ? "" : scope.trim().toLowerCase(Locale.ROOT);
                if (value.isEmpty()) {
                    continue;
                }
                if (!ALLOWED.contains(value)) {
                    throw new IllegalArgumentException("scope 仅支持 chat / sessions / workflows / knowledge / a2a，不允许 admin");
                }
                if (!out.contains(value)) {
                    out.add(value);
                }
            }
        }
        if (out.isEmpty()) {
            out.add(CHAT);
        }
        return out;
    }

    /** 解析空格/逗号分隔的 scope 文本。 */
    public static List<String> parseScopeText(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : text.trim().split("[\\s,]+")) {
            if (!part.isBlank()) {
                out.add(part);
            }
        }
        return out;
    }

    /** 解析落库的 JSON 数组；损坏时回退最小 scope chat。 */
    public static List<String> parseScopesJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of(CHAT);
        }
        try {
            Object parsed = io.github.xiaou61.plugento.common.util.Utils.jsonMapper()
                    .readValue(json, Object.class);
            if (parsed instanceof List<?> list) {
                List<String> out = new ArrayList<>();
                for (Object item : list) {
                    String value = item == null ? "" : String.valueOf(item).trim().toLowerCase(Locale.ROOT);
                    if (ALLOWED.contains(value) && !out.contains(value)) {
                        out.add(value);
                    }
                }
                if (!out.isEmpty()) {
                    return out;
                }
            }
        } catch (RuntimeException ignored) {
            // 损坏的 scope 记录回退最小权限
        }
        return List.of(CHAT);
    }

    /** 无需 scope 的基础元数据接口（凭证本身仍需有效）。 */
    public static boolean alwaysAllowed(String path) {
        return "/api/v1/auth/me".equals(path) || "/api/v1/capabilities".equals(path);
    }

    /**
     * 路径所需的任一匹配 scope 列表；返回 null 表示免 scope（基础元数据），
     * 返回 ["admin"] 表示仅管理员能力（普通 OAuth/API Key 凭证不可访问）。
     */
    public static List<String> requiredScopes(String path) {
        if (path == null || path.isEmpty()) {
            return List.of(ADMIN);
        }
        if (alwaysAllowed(path)) {
            return null;
        }
        if (path.equals("/api/v1/sessions") || path.startsWith("/api/v1/sessions/")) {
            return List.of(CHAT, SESSIONS);
        }
        if (path.equals("/api/v1/runs") || path.startsWith("/api/v1/runs/")) {
            return List.of(CHAT);
        }
        if (path.equals("/api/v1/ag-ui/run") || path.startsWith("/api/v1/ag-ui/")) {
            return List.of(CHAT);
        }
        if (path.equals("/api/v1/agents") || path.startsWith("/api/v1/agents/")) {
            return List.of(CHAT);
        }
        if (path.equals("/api/v1/skills")) {
            return List.of(CHAT);
        }
        if (path.startsWith("/api/v1/files/")) {
            // a2a 凭证可下载 A2A 产物文件（PDF/图片等大产物以 url part 返回）
            return List.of(CHAT, A2A);
        }
        if (path.equals("/api/v1/a2a") || path.startsWith("/api/v1/a2a/")) {
            return List.of(A2A);
        }
        if (path.equals("/api/v1/admin/workflows") || path.startsWith("/api/v1/admin/workflows/")
                || path.equals("/api/v1/admin/workflow-runs") || path.startsWith("/api/v1/admin/workflow-runs/")
                || path.equals("/api/v1/workflow-approvals") || path.startsWith("/api/v1/workflow-approvals/")) {
            return List.of(WORKFLOWS);
        }
        if (path.equals("/api/v1/knowledge") || path.startsWith("/api/v1/knowledge/")
                || path.equals("/api/v1/memory") || path.startsWith("/api/v1/memory/")
                || path.equals("/api/v1/admin/knowledge-bases") || path.startsWith("/api/v1/admin/knowledge-bases/")
                || path.equals("/api/v1/admin/knowledge-embedding")
                || path.startsWith("/api/v1/admin/knowledge-embedding/")
                || path.equals("/api/v1/admin/knowledge-api-tokens")
                || path.startsWith("/api/v1/admin/knowledge-api-tokens/")) {
            return List.of(KNOWLEDGE);
        }
        return List.of(ADMIN);
    }

    /** 给定已授予 scope 是否允许访问该路径；未知路径默认拒绝。 */
    public static boolean allows(List<String> granted, String path) {
        List<String> required = requiredScopes(path);
        if (required == null) {
            return true;
        }
        if (granted == null || granted.isEmpty()) {
            return false;
        }
        for (String scope : required) {
            if (granted.contains(scope)) {
                return true;
            }
        }
        return false;
    }

    /** 403 错误里的所需 scope 描述（形如 chat 或 admin）。 */
    public static String requiredLabel(String path) {
        List<String> required = requiredScopes(path);
        if (required == null) {
            return "";
        }
        return String.join(" 或 ", required);
    }

    /** 计算请求可授予的 scope 交集：请求为空用客户端允许范围，越界或非法抛 400。 */
    public static List<String> narrowScopes(List<String> clientScopes, List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return List.copyOf(clientScopes);
        }
        List<String> normalized = normalizeScopes(requested);
        Set<String> allowed = new LinkedHashSet<>(clientScopes == null ? List.of() : clientScopes);
        for (String scope : normalized) {
            if (!allowed.contains(scope)) {
                throw new IllegalArgumentException("请求的 scope 超出客户端允许范围：" + scope);
            }
        }
        return normalized;
    }
}
