package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Digests;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.admin.WebhookTriggerApi;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.common.RateLimitExceededException;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.trigger.TriggerDispatchApi;
import io.github.xiaou61.plugento.kernel.persistence.WebhookTriggerMapper;
import io.github.xiaou61.plugento.kernel.persistence.WebhookTriggerRow;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Webhook 事件触发器：token 公开入口 + 管理端 CRUD；触发时以创建者身份向绑定会话 startRun。 */
@Service
public class WebhookTriggerService implements WebhookTriggerApi {

    private static final Logger log = LoggerFactory.getLogger(WebhookTriggerService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WebhookTriggerMapper mapper;
    private final SessionAccess sessionAccess;
    private final TriggerDispatchApi triggerDispatch;
    private final AuditLogApi auditLogApi;
    private final WebhookRateLimiter rateLimiter;
    private final PlatformSettingsApi settingsApi;
    private final PromptTemplateApi promptTemplateApi;

    public WebhookTriggerService(WebhookTriggerMapper mapper, SessionAccess sessionAccess,
            TriggerDispatchApi triggerDispatch, AuditLogApi auditLogApi, WebhookRateLimiter rateLimiter,
            PlatformSettingsApi settingsApi, PromptTemplateApi promptTemplateApi) {
        this.mapper = mapper;
        this.sessionAccess = sessionAccess;
        this.triggerDispatch = triggerDispatch;
        this.auditLogApi = auditLogApi;
        this.rateLimiter = rateLimiter;
        this.settingsApi = settingsApi;
        this.promptTemplateApi = promptTemplateApi;
    }

    @Override
    public PageResult<WebhookTriggerView> list(long workspaceId, PageQuery query) {
        List<WebhookTriggerView> items = mapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
        return PageResult.slice(items, query);
    }

    @Override
    @Transactional
    public WebhookTriggerCreateResult create(long workspaceId, long userId, WebhookTriggerInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String name = requireText(input.name(), "name", 100);
        Long templateId = PromptTemplateService.normalizeTemplateId(input.promptTemplateId());
        Map<String, String> promptVariables = templateId == null ? Map.of()
                : PromptTemplateService.normalizePromptValues(input.promptVariables());
        promptTemplateApi.validateBinding(workspaceId, templateId, input.promptVersionNo(), promptVariables);
        String prompt = templateId != null
                ? optionalText(input.prompt(), "prompt", 10000)
                : requireText(input.prompt(), "prompt", 10000);
        Long sessionId = input.sessionId();
        if (sessionId == null) {
            throw new IllegalArgumentException("sessionId 不能为空");
        }
        sessionAccess.require(workspaceId, userId, sessionId, SessionRole.PARTICIPANT);
        String token = newToken();
        Instant now = Instant.now();
        WebhookTriggerRow row = new WebhookTriggerRow();
        row.workspaceId = workspaceId;
        row.name = name;
        row.tokenHash = Digests.sha256Hex(token);
        row.tokenPrefix = token.substring(0, 12);
        row.sessionId = sessionId;
        row.prompt = prompt;
        row.promptTemplateId = templateId;
        row.promptVersionNo = templateId == null ? null : input.promptVersionNo();
        row.promptVariablesJson = templateId == null ? null
                : PromptTemplateService.serializeVariableValues(promptVariables);
        row.rateLimitPerMinute = Boolean.TRUE.equals(input.usePlatformRateLimit()) || input.rateLimitPerMinute() == null
                ? null : normalizeRateLimit(input.rateLimitPerMinute());
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = userId;
        row.createdAt = now;
        row.updatedAt = now;
        mapper.insert(row);
        Map<String, Object> after = snapshot(row);
        after.put("id", row.id);
        AuditChanges.record(null, after);
        return new WebhookTriggerCreateResult(toView(row), token);
    }

    @Override
    @Transactional
    public WebhookTriggerView update(long workspaceId, long id, WebhookTriggerInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        WebhookTriggerRow row = mapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("Webhook 触发器不存在：" + id));
        Map<String, Object> before = snapshot(row);
        if (input.name() != null) {
            row.name = requireText(input.name(), "name", 100);
        }
        boolean bindingChanged = false;
        if (input.promptTemplateId() != null) {
            if (input.promptTemplateId() <= 0) {
                row.promptTemplateId = null;
                row.promptVersionNo = null;
                row.promptVariablesJson = null;
            } else {
                row.promptTemplateId = input.promptTemplateId();
                row.promptVersionNo = input.promptVersionNo();
                row.promptVariablesJson = PromptTemplateService.serializeVariableValues(
                        PromptTemplateService.normalizePromptValues(input.promptVariables()));
            }
            bindingChanged = true;
        } else if (row.promptTemplateId != null
                && (input.promptVersionNo() != null || input.promptVariables() != null)) {
            row.promptVersionNo = input.promptVersionNo();
            row.promptVariablesJson = PromptTemplateService.serializeVariableValues(
                    PromptTemplateService.normalizePromptValues(input.promptVariables()));
            bindingChanged = true;
        }
        if (input.prompt() != null) {
            row.prompt = row.promptTemplateId != null
                    ? optionalText(input.prompt(), "prompt", 10000)
                    : requireText(input.prompt(), "prompt", 10000);
            bindingChanged = true;
        }
        if (bindingChanged) {
            if (row.promptTemplateId != null) {
                promptTemplateApi.validateBinding(workspaceId, row.promptTemplateId, row.promptVersionNo,
                        PromptTemplateService.parseVariableValues(row.promptVariablesJson));
            } else if (row.prompt == null || row.prompt.isBlank()) {
                throw new IllegalArgumentException("prompt 不能为空");
            }
        }
        if (input.sessionId() != null) {
            sessionAccess.require(workspaceId, row.createdBy, input.sessionId(), SessionRole.PARTICIPANT);
            row.sessionId = input.sessionId();
        }
        if (Boolean.TRUE.equals(input.usePlatformRateLimit())) {
            row.rateLimitPerMinute = null;
        } else if (input.rateLimitPerMinute() != null) {
            row.rateLimitPerMinute = normalizeRateLimit(input.rateLimitPerMinute());
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        row.updatedAt = Instant.now();
        mapper.update(row);
        AuditChanges.record(before, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public void delete(long workspaceId, long id) {
        WebhookTriggerRow row = mapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("Webhook 触发器不存在：" + id));
        mapper.delete(id, workspaceId);
        AuditChanges.record(snapshot(row), null);
    }

    /** 公开入口：按 token 哈希查找并触发；token 原文不落库。不要包事务：startRun 需先看到已提交的 Run 行。 */
    @Override
    public WebhookTriggerRunResult trigger(String token, Map<String, Object> payload) {
        if (token == null || token.isBlank()) {
            throw new NotFoundException("Webhook 触发器不存在或已停用");
        }
        WebhookTriggerRow row = mapper.findByTokenHash(Digests.sha256Hex(token))
                .orElseThrow(() -> new NotFoundException("Webhook 触发器不存在或已停用"));
        if (row.enabled == null || !row.enabled) {
            throw new NotFoundException("Webhook 触发器不存在或已停用");
        }
        String prompt = renderPrompt(row, payload);
        if (payload != null && !payload.isEmpty()) {
            prompt = prompt + "\n\n[Webhook 事件]\n" + Json.stringify(payload);
        }
        try {
            int limitPerMinute = row.rateLimitPerMinute != null
                    ? row.rateLimitPerMinute
                    : settingsApi.getInt(row.workspaceId, "webhook.rateLimitPerMin");
            if (!rateLimiter.tryAcquire(row.id, limitPerMinute)) {
                throw new RateLimitExceededException("Webhook 触发过于频繁，请稍后再试");
            }
            RunView run = triggerDispatch.startRun(row.workspaceId, row.createdBy, row.sessionId, prompt, "webhook");
            markTriggeredQuietly(row.id, null);
            recordFireAudit(row, true, null, 200);
            return new WebhookTriggerRunResult(run.id(), run.status());
        } catch (RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            int status = statusFor(e);
            markTriggeredQuietly(row.id, message);
            recordFireAudit(row, false, message, status);
            throw e;
        }
    }

    /** 触发时渲染提示词：引用模板按线上/固定版本 + 变量值渲染，纯文本也支持 {{> key}} 与内置变量（含 payload）。 */
    private String renderPrompt(WebhookTriggerRow row, Map<String, Object> payload) {
        Map<String, String> context = new java.util.HashMap<>();
        context.put("date", java.time.LocalDate.now().toString());
        context.put("datetime", java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        if (payload != null && !payload.isEmpty()) {
            context.put("payload", Json.stringify(payload));
        }
        Map<String, String> values = PromptTemplateService.parseVariableValues(row.promptVariablesJson);
        if (row.promptTemplateId != null) {
            return promptTemplateApi.renderTemplate(row.workspaceId, row.promptTemplateId, row.promptVersionNo,
                    values, context);
        }
        return promptTemplateApi.renderText(row.workspaceId, row.prompt, values, context);
    }

    /** 触发结果回写失败时只告警，不覆盖原始异常；公开入口的错误状态以主流程为准。 */
    private void markTriggeredQuietly(long triggerId, String errorMessage) {
        try {
            String truncated = errorMessage == null || errorMessage.length() <= 1000
                    ? errorMessage : errorMessage.substring(0, 1000);
            mapper.markTriggered(triggerId, Instant.now(), truncated, Instant.now());
        } catch (RuntimeException e) {
            log.warn("回写 Webhook 触发状态失败（trigger={}）：{}", triggerId, e.getMessage());
        }
    }

    /** 公开入口没有登录 principal，由服务层手动记录审计；不记录 URL token 原文，写入失败不影响触发结果。 */
    private void recordFireAudit(WebhookTriggerRow row, boolean success, String errorMessage, int statusCode) {
        try {
            auditLogApi.record(new AuditLogApi.AuditLogEntry(
                    row.workspaceId, row.createdBy, null, null, null,
                    "webhook-trigger.fire", "Webhook 触发器触发", "POST",
                    "/api/v1/triggers/webhook/{token}", "webhook-trigger", String.valueOf(row.id),
                    statusCode, success, errorMessage,
                    null, null, null, null));
        } catch (RuntimeException e) {
            log.warn("记录 Webhook 触发审计失败（trigger={}）：{}", row.id, e.getMessage());
        }
    }

    private static int statusFor(RuntimeException e) {
        if (e instanceof NotFoundException) {
            return 404;
        }
        if (e instanceof AccessDeniedException) {
            return 403;
        }
        if (e instanceof IllegalArgumentException) {
            return 400;
        }
        if (e instanceof RateLimitExceededException) {
            return 429;
        }
        return 500;
    }

    private static int normalizeRateLimit(int value) {
        if (value < 0 || value > 600) {
            throw new IllegalArgumentException("单触发器限流需在 0 到 600 之间（0 表示关闭限流）");
        }
        return value;
    }

    private WebhookTriggerView toView(WebhookTriggerRow row) {
        return new WebhookTriggerView(
                row.id,
                row.name,
                row.tokenPrefix,
                row.sessionId,
                row.prompt,
                row.rateLimitPerMinute,
                row.enabled == null || row.enabled,
                row.createdBy,
                row.lastTriggeredAt,
                row.lastError,
                row.createdAt,
                row.updatedAt,
                row.promptTemplateId,
                row.promptVersionNo,
                PromptTemplateService.parseVariableValues(row.promptVariablesJson));
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "wht_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " 长度不能超过 " + maxLength);
        }
        return trimmed;
    }

    private static String optionalText(String value, String field, int maxLength) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " 长度不能超过 " + maxLength);
        }
        return trimmed;
    }

    private static Map<String, Object> snapshot(WebhookTriggerRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", row.name);
        out.put("sessionId", row.sessionId);
        out.put("prompt", row.prompt);
        out.put("promptTemplateId", row.promptTemplateId);
        out.put("promptVersionNo", row.promptVersionNo);
        out.put("promptVariables", PromptTemplateService.parseVariableValues(row.promptVariablesJson));
        out.put("rateLimitPerMinute", row.rateLimitPerMinute);
        out.put("enabled", row.enabled);
        return out;
    }
}
