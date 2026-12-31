package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aApi;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aException;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * A2A v1.0 出站协议端点（HTTP+JSON 1.0 绑定 + Streaming SSE，ADR-0099）：
 * Agent Card 发现（/.well-known/agent-card.json 与公开卡片端点）、JWKS，以及需要 scope=a2a 凭证的
 * SendMessage / SendStreamingMessage / GetTask / ListTasks / CancelTask / SubscribeToTask。
 * 可选模块 plugento-a2a 由平台设置 features.a2a 控制（默认关闭，关闭时统一 404）。
 */
@RestController
public class A2aServerController {

    public static final MediaType A2A_JSON = MediaType.parseMediaType("application/a2a+json");
    private static final String VERSION_HEADER = "A2A-Version";

    private final ObjectProvider<A2aApi> a2aApi;
    private final PlatformSettingsApi settingsApi;
    private final long defaultWorkspaceId;

    public A2aServerController(ObjectProvider<A2aApi> a2aApi, PlatformSettingsApi settingsApi,
            @Value("${plugento.a2a.workspace-id:1}") long defaultWorkspaceId) {
        this.a2aApi = a2aApi;
        this.settingsApi = settingsApi;
        this.defaultWorkspaceId = defaultWorkspaceId <= 0 ? 1L : defaultWorkspaceId;
    }

    // ---------- 公开发现 ----------

    @GetMapping("/.well-known/agent-card.json")
    public ResponseEntity<Map<String, Object>> wellKnownAgentCard(HttpServletRequest request) {
        long workspaceId = defaultWorkspaceId;
        A2aApi api = api(workspaceId);
        try {
            Map<String, Object> card = api.defaultAgentCard(workspaceId, baseUrl(request));
            return a2aJson(card);
        } catch (NotFoundException e) {
            throw new A2aException(404, "NOT_FOUND", Utils.errorMessage(e, 300));
        }
    }

    @GetMapping("/api/v1/a2a/agent-cards/{targetKey}")
    public ResponseEntity<Map<String, Object>> agentCard(@PathVariable String targetKey,
            HttpServletRequest request) {
        long workspaceId = defaultWorkspaceId;
        A2aApi api = api(workspaceId);
        return a2aJson(api.agentCard(workspaceId, targetKey, baseUrl(request)));
    }

    @GetMapping("/api/v1/a2a/jwks.json")
    public ResponseEntity<Map<String, Object>> jwks() {
        A2aApi api = api(defaultWorkspaceId);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(api.jwks());
    }

    // ---------- 协议操作（需 scope=a2a 凭证） ----------

    @AuditAction(action = "a2a.message.send", description = "A2A 发送消息", targetType = "a2a_task")
    @PostMapping("/api/v1/a2a/message:send")
    public ResponseEntity<Map<String, Object>> sendMessage(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        A2aApi api = api(user.workspaceId());
        api.requireSupportedVersion(versionOf(request, null));
        long timeoutSeconds = settingsApi.getInt(user.workspaceId(), "a2a.requestTimeoutSeconds");
        Map<String, Object> result = api.sendMessage(user.workspaceId(), user.userId(), user.role(), body,
                timeoutSeconds * 1000L, baseUrl(request));
        setTargetId(request, result);
        return a2aJson(result);
    }

    @AuditAction(action = "a2a.message.stream", description = "A2A 流式发送消息", targetType = "a2a_task")
    @PostMapping(value = "/api/v1/a2a/message:stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sendStreamingMessage(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        A2aApi api = api(user.workspaceId());
        api.requireSupportedVersion(versionOf(request, null));
        String baseUrl = baseUrl(request);
        Map<String, Object> initial = api.sendMessage(user.workspaceId(), user.userId(), user.role(), body, 0L,
                baseUrl);
        setTargetId(request, initial);
        String taskId = taskIdOf(initial);
        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        emitter.onCompletion(() -> cancelled.set(true));
        emitter.onTimeout(() -> cancelled.set(true));
        emitter.onError(error -> cancelled.set(true));
        sendSse(emitter, initial);
        Thread.ofVirtual().start(() -> {
            try {
                api.streamTaskUpdates(user.workspaceId(), user.userId(), taskId, baseUrl,
                        event -> sendSse(emitter, event), cancelled::get);
                emitter.complete();
            } catch (RuntimeException e) {
                try {
                    emitter.completeWithError(e);
                } catch (RuntimeException ignored) {
                    // 连接已关闭
                }
            }
        });
        return emitter;
    }

    @GetMapping("/api/v1/a2a/tasks")
    public ResponseEntity<Map<String, Object>> listTasks(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam Map<String, String> params,
            HttpServletRequest request) {
        A2aApi api = api(user.workspaceId());
        api.requireSupportedVersion(versionOf(request, params));
        return a2aJson(api.listTasks(user.workspaceId(), user.userId(), params, baseUrl(request)));
    }

    @GetMapping("/api/v1/a2a/tasks/{id:[^:]+}")
    public ResponseEntity<Map<String, Object>> getTask(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String id,
            @RequestParam(required = false) Integer historyLength,
            HttpServletRequest request) {
        A2aApi api = api(user.workspaceId());
        api.requireSupportedVersion(versionOf(request, null));
        return a2aJson(api.getTask(user.workspaceId(), user.userId(), id, historyLength, baseUrl(request)));
    }

    @AuditAction(action = "a2a.task.cancel", description = "A2A 取消任务", targetType = "a2a_task")
    @PostMapping("/api/v1/a2a/tasks/{id:[^:]+}:cancel")
    public ResponseEntity<Map<String, Object>> cancelTask(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        A2aApi api = api(user.workspaceId());
        api.requireSupportedVersion(versionOf(request, null));
        request.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, id);
        return a2aJson(api.cancelTask(user.workspaceId(), user.userId(), id, baseUrl(request)));
    }

    @AuditAction(action = "a2a.task.subscribe", description = "A2A 订阅任务更新", targetType = "a2a_task")
    @PostMapping(value = "/api/v1/a2a/tasks/{id:[^:]+}:subscribe", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribeTask(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        A2aApi api = api(user.workspaceId());
        api.requireSupportedVersion(versionOf(request, null));
        String baseUrl = baseUrl(request);
        Map<String, Object> initialTask = api.prepareTaskSubscription(user.workspaceId(), user.userId(), id, baseUrl);
        request.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, id);
        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        emitter.onCompletion(() -> cancelled.set(true));
        emitter.onTimeout(() -> cancelled.set(true));
        emitter.onError(error -> cancelled.set(true));
        sendSse(emitter, Map.of("task", initialTask));
        Thread.ofVirtual().start(() -> {
            try {
                api.streamTaskUpdates(user.workspaceId(), user.userId(), id, baseUrl,
                        event -> sendSse(emitter, event), cancelled::get);
                emitter.complete();
            } catch (RuntimeException e) {
                try {
                    emitter.completeWithError(e);
                } catch (RuntimeException ignored) {
                    // 连接已关闭
                }
            }
        });
        return emitter;
    }

    // ---------- 辅助 ----------

    private A2aApi api(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "a2a")) {
            throw new A2aException(404, "NOT_FOUND", "A2A 模块未启用");
        }
        A2aApi api = a2aApi.getIfAvailable();
        if (api == null) {
            throw new A2aException(404, "NOT_FOUND", "A2A 模块未启用");
        }
        return api;
    }

    private static ResponseEntity<Map<String, Object>> a2aJson(Map<String, Object> body) {
        return ResponseEntity.ok().contentType(A2A_JSON).body(body);
    }

    private static String versionOf(HttpServletRequest request, Map<String, String> params) {
        String header = request.getHeader(VERSION_HEADER);
        if (header != null && !header.isBlank()) {
            return header.trim();
        }
        String query = request.getParameter(VERSION_HEADER);
        if (query != null && !query.isBlank()) {
            return query.trim();
        }
        if (params != null) {
            for (Map.Entry<String, String> entry : params.entrySet()) {
                if (VERSION_HEADER.equalsIgnoreCase(entry.getKey()) && entry.getValue() != null) {
                    return entry.getValue().trim();
                }
            }
        }
        return "";
    }

    private static String baseUrl(HttpServletRequest request) {
        String scheme = request.getScheme();
        String proto = request.getHeader("X-Forwarded-Proto");
        if (proto != null && !proto.isBlank()) {
            scheme = proto.split(",")[0].trim();
        }
        String host = request.getHeader("X-Forwarded-Host");
        if (host == null || host.isBlank()) {
            host = request.getHeader("Host");
        }
        if (host != null && !host.isBlank()) {
            host = host.split(",")[0].trim();
        } else {
            int port = request.getServerPort();
            host = request.getServerName() + (port > 0 ? ":" + port : "");
        }
        return scheme + "://" + host;
    }

    @SuppressWarnings("unchecked")
    private static void setTargetId(HttpServletRequest request, Map<String, Object> result) {
        Object task = result == null ? null : result.get("task");
        if (task instanceof Map<?, ?> map && map.get("id") != null) {
            request.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(map.get("id")));
        }
    }

    @SuppressWarnings("unchecked")
    private static String taskIdOf(Map<String, Object> result) {
        Object task = result == null ? null : result.get("task");
        if (task instanceof Map<?, ?> map && map.get("id") != null) {
            return String.valueOf(map.get("id"));
        }
        throw new IllegalStateException("A2A 任务创建结果缺少 task.id");
    }

    private static void sendSse(SseEmitter emitter, Map<String, Object> event) {
        try {
            emitter.send(SseEmitter.event().data(Utils.stringify(event)));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("A2A SSE 发送失败：" + Utils.errorMessage(e, 120));
        }
    }
}
