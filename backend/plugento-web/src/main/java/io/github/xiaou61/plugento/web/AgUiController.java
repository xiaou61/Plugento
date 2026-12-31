package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.RunSubscription;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionDetail;
import io.github.xiaou61.plugento.kernel.api.chat.SessionView;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * AG-UI 兼容事件端点（ADR-0101）：第三方前端以 AG-UI RunAgentInput 发起对话，服务端以 SSE 输出 AG-UI 事件
 * （RUN_STARTED / TEXT_MESSAGE_* / THINKING_* / TOOL_CALL_* / STATE_SNAPSHOT / CUSTOM / RUN_FINISHED / RUN_ERROR）。
 * 复用现有 ChatApi 的会话与 Run 执行链路；认证沿用 Cookie / PAT / OAuth / 应用级 API Key（需 chat scope）。
 */
@RestController
@RequestMapping("/api/v1/ag-ui")
public class AgUiController {

    public record AgUiMessage(String id, String role, Object content) {}

    public record AgUiRunInput(String threadId, String runId, Long sessionId, String title, Long agentProfileId,
            List<AgUiMessage> messages, Object state, Object tools, Object context, Object forwardedProps) {}

    private final ChatApi chatApi;

    public AgUiController(ChatApi chatApi) {
        this.chatApi = chatApi;
    }

    // AG-UI 客户端常只带 Accept: text/event-stream；本地异常处理显式返回 JSON，避免内容协商 406

    @org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class)
    public org.springframework.http.ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return error(org.springframework.http.HttpStatus.BAD_REQUEST, e.getMessage(), "请求不合法");
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(io.github.xiaou61.plugento.kernel.api.chat.NotFoundException.class)
    public org.springframework.http.ResponseEntity<Map<String, String>> notFound(RuntimeException e) {
        return error(org.springframework.http.HttpStatus.NOT_FOUND, e.getMessage(), "资源不存在");
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(AccessDeniedException.class)
    public org.springframework.http.ResponseEntity<Map<String, String>> forbidden(RuntimeException e) {
        return error(org.springframework.http.HttpStatus.FORBIDDEN, e.getMessage(), "无权限");
    }

    @org.springframework.web.bind.annotation.ExceptionHandler({
            io.github.xiaou61.plugento.kernel.api.chat.QuotaExceededException.class,
            io.github.xiaou61.plugento.kernel.api.common.RateLimitExceededException.class})
    public org.springframework.http.ResponseEntity<Map<String, String>> tooManyRequests(RuntimeException e) {
        return error(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, e.getMessage(), "请求过于频繁");
    }

    private static org.springframework.http.ResponseEntity<Map<String, String>> error(
            org.springframework.http.HttpStatus status, String message, String fallback) {
        return org.springframework.http.ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", message == null || message.isBlank() ? fallback : message));
    }

    @AuditAction(action = "ag-ui.run", description = "AG-UI 兼容端点发起 Agent 运行", targetType = "run")
    @PostMapping(value = "/run", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter run(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) AgUiRunInput input,
            HttpServletRequest http) {
        if (input == null || input.messages() == null || input.messages().isEmpty()) {
            throw new IllegalArgumentException("缺少 messages");
        }
        String content = lastUserText(input.messages());
        if (content.isBlank()) {
            throw new IllegalArgumentException("缺少用户消息文本");
        }
        if (content.length() > 32_000) {
            throw new IllegalArgumentException("用户消息超过 32000 字符上限");
        }
        long workspaceId = user.workspaceId();
        long userId = user.userId();
        Long boundAgent = boundAgentId(http);
        long sessionId;
        if (input.sessionId() != null) {
            sessionId = input.sessionId();
            if (boundAgent != null) {
                SessionDetail detail = chatApi.getSession(workspaceId, userId, sessionId);
                Long agentId = detail.session() == null ? null : detail.session().agentProfileId();
                if (agentId == null || !agentId.equals(boundAgent)) {
                    throw new AccessDeniedException("该 API Key 仅可访问绑定的 Agent");
                }
            }
        } else {
            Long agentId = boundAgent != null ? boundAgent : input.agentProfileId();
            String title = input.title() != null && !input.title().isBlank()
                    ? input.title().trim()
                    : Utils.truncate(Utils.oneLine(content, 60), 60);
            SessionView session = chatApi.createSession(workspaceId, userId, title, agentId);
            sessionId = session.id();
        }
        RunView run = chatApi.startRun(workspaceId, userId, sessionId, content, List.of(), null, List.of());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(run.id()));
        String threadId = input.threadId() == null || input.threadId().isBlank()
                ? String.valueOf(sessionId) : Utils.truncate(input.threadId().trim(), 120);
        SseEmitter emitter = new SseEmitter(0L);
        AgUiEventMapper mapper = new AgUiEventMapper(threadId, String.valueOf(run.id()));
        if (!send(emitter, mapper.started(), false)) {
            return emitter;
        }
        RunSubscription subscription = chatApi.subscribeRun(workspaceId, userId, run.id(), 0, event -> {
            for (Map<String, Object> out : mapper.map(event)) {
                Object type = out.get("type");
                boolean terminal = "RUN_FINISHED".equals(type) || "RUN_ERROR".equals(type);
                if (terminal) {
                    send(emitter, out, true);
                } else {
                    send(emitter, out, false);
                }
                if (terminal) {
                    break;
                }
            }
        });
        emitter.onCompletion(subscription::close);
        emitter.onTimeout(subscription::close);
        emitter.onError(error -> subscription.close());
        return emitter;
    }

    /** 取最后一条 user 消息的纯文本（content 可为字符串或 [{type:'text', text}] 片段数组）。 */
    static String lastUserText(List<AgUiMessage> messages) {
        AgUiMessage target = null;
        for (AgUiMessage message : messages) {
            if (message != null && "user".equalsIgnoreCase(message.role())) {
                target = message;
            }
        }
        if (target == null) {
            for (int i = messages.size() - 1; i >= 0; i--) {
                if (messages.get(i) != null) {
                    target = messages.get(i);
                    break;
                }
            }
        }
        return target == null ? "" : extractText(target.content());
    }

    private static String extractText(Object content) {
        if (content == null) {
            return "";
        }
        if (content instanceof String text) {
            return text.trim();
        }
        if (content instanceof List<?> parts) {
            StringBuilder out = new StringBuilder();
            for (Object part : parts) {
                if (part instanceof Map<?, ?> map) {
                    Object type = map.get("type");
                    Object text = map.get("text");
                    if ((type == null || "text".equals(String.valueOf(type))) && text != null) {
                        if (!out.isEmpty()) {
                            out.append('\n');
                        }
                        out.append(text);
                    }
                } else if (part instanceof String text && !text.isBlank()) {
                    if (!out.isEmpty()) {
                        out.append('\n');
                    }
                    out.append(text);
                }
            }
            return out.toString().trim();
        }
        return String.valueOf(content).trim();
    }

    private static Long boundAgentId(HttpServletRequest http) {
        Object value = http.getAttribute(AuthFilter.API_KEY_AGENT_ATTRIBUTE);
        return value instanceof Number number ? number.longValue() : null;
    }

    /** 发送一帧 AG-UI SSE（data 为单个 JSON 对象）；terminal 时正常结束流，写入失败时关闭连接。 */
    private static boolean send(SseEmitter emitter, Map<String, Object> payload, boolean terminal) {
        try {
            emitter.send(SseEmitter.event().data(Utils.stringify(payload)));
            if (terminal) {
                emitter.complete();
            }
            return true;
        } catch (IOException | RuntimeException e) {
            try {
                emitter.completeWithError(e);
            } catch (RuntimeException ignored) {
                // 连接已关闭
            }
            return false;
        }
    }
}
