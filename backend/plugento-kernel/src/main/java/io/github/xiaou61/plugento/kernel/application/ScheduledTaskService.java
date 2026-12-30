package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.ScheduledTaskApi;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskMapper;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskRow;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 定时触发器管理：scheduled_tasks CRUD + nextRunAt 计算；调度执行见 ScheduledTaskScheduler。 */
@Service
public class ScheduledTaskService implements ScheduledTaskApi {

    private final ScheduledTaskMapper taskMapper;
    private final SessionAccess sessionAccess;
    private final PromptTemplateApi promptTemplateApi;
    private final long pollIntervalMs;

    public ScheduledTaskService(ScheduledTaskMapper taskMapper, SessionAccess sessionAccess,
            PromptTemplateApi promptTemplateApi,
            @Value("${plugento.scheduled-tasks.poll-interval-ms:15000}") long pollIntervalMs) {
        this.taskMapper = taskMapper;
        this.sessionAccess = sessionAccess;
        this.promptTemplateApi = promptTemplateApi;
        this.pollIntervalMs = pollIntervalMs;
    }

    @Override
    public PageResult<ScheduledTaskView> list(long workspaceId, PageQuery query) {
        List<ScheduledTaskView> items = taskMapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
        return PageResult.slice(items, query);
    }

    @Override
    @Transactional
    public ScheduledTaskView create(long workspaceId, long userId, ScheduledTaskInput input) {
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
        String cron = requireCron(input.cronExpression());
        Long sessionId = input.sessionId();
        if (sessionId == null) {
            throw new IllegalArgumentException("sessionId 不能为空");
        }
        sessionAccess.require(workspaceId, userId, sessionId, SessionRole.PARTICIPANT);
        Instant now = Instant.now();
        ScheduledTaskRow row = new ScheduledTaskRow();
        row.workspaceId = workspaceId;
        row.sessionId = sessionId;
        row.name = name;
        row.cronExpression = cron;
        row.prompt = prompt;
        row.promptTemplateId = templateId;
        row.promptVersionNo = templateId == null ? null : input.promptVersionNo();
        row.promptVariablesJson = templateId == null ? null
                : PromptTemplateService.serializeVariableValues(promptVariables);
        applyPush(row, input.pushChannelType(), input.pushChannelKey(), input.pushTarget());
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = userId;
        row.createdAt = now;
        row.updatedAt = now;
        taskMapper.insert(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", row.id);
        after.put("name", row.name);
        after.put("cronExpression", row.cronExpression);
        AuditChanges.record(null, after);
        return toView(row);
    }

    @Override
    @Transactional
    public ScheduledTaskView update(long workspaceId, long id, ScheduledTaskInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        ScheduledTaskRow row = taskMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("定时触发器不存在：" + id));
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
        if (input.cronExpression() != null) {
            row.cronExpression = requireCron(input.cronExpression());
        }
        if (input.sessionId() != null) {
            sessionAccess.require(workspaceId, row.createdBy, input.sessionId(), SessionRole.PARTICIPANT);
            row.sessionId = input.sessionId();
        }
        if (input.pushChannelType() != null || input.pushChannelKey() != null || input.pushTarget() != null) {
            applyPush(row, input.pushChannelType(), input.pushChannelKey(), input.pushTarget());
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        row.updatedAt = Instant.now();
        taskMapper.update(row);
        AuditChanges.record(before, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public void delete(long workspaceId, long id) {
        ScheduledTaskRow row = taskMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("定时触发器不存在：" + id));
        Map<String, Object> before = snapshot(row);
        taskMapper.delete(id, workspaceId);
        AuditChanges.record(before, null);
    }

    private ScheduledTaskView toView(ScheduledTaskRow row) {
        return new ScheduledTaskView(
                row.id,
                row.sessionId,
                row.name,
                row.cronExpression,
                row.prompt,
                row.enabled == null || row.enabled,
                row.createdBy,
                row.lastRunAt,
                row.lastError,
                nextRunAt(row),
                row.createdAt,
                row.updatedAt,
                row.promptTemplateId,
                row.promptVersionNo,
                PromptTemplateService.parseVariableValues(row.promptVariablesJson),
                row.pushChannelType,
                row.pushChannelKey,
                row.pushTarget);
    }

    private static void applyPush(ScheduledTaskRow row, String type, String key, String target) {
        String t = Utils.trimToNull(type);
        String k = Utils.trimToNull(key);
        String p = Utils.trimToNull(target);
        if (t == null && k == null && p == null) {
            row.pushChannelType = null;
            row.pushChannelKey = null;
            row.pushTarget = null;
            return;
        }
        if (t == null || p == null) {
            throw new IllegalArgumentException("推送配置需填写 pushChannelType 与 pushTarget");
        }
        String normalized = t.toLowerCase(java.util.Locale.ROOT);
        if (!List.of("wecom", "dingtalk", "feishu", "email").contains(normalized)) {
            throw new IllegalArgumentException("pushChannelType 只支持 wecom、dingtalk、feishu 或 email");
        }
        if ("email".equals(normalized)) {
            k = k == null ? "" : k;
            if (!p.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
                throw new IllegalArgumentException("email 推送目标需为合法邮箱地址");
            }
        } else if (k == null) {
            throw new IllegalArgumentException("推送配置需同时填写 pushChannelType、pushChannelKey 与 pushTarget");
        }
        if (k.length() > 64) {
            throw new IllegalArgumentException("pushChannelKey 长度不能超过 64");
        }
        if (p.length() > 128) {
            throw new IllegalArgumentException("pushTarget 长度不能超过 128");
        }
        row.pushChannelType = normalized;
        row.pushChannelKey = k;
        row.pushTarget = p;
    }

    static Instant nextRunAt(ScheduledTaskRow row) {
        if (row.cronExpression == null || row.cronExpression.isBlank()) {
            return null;
        }
        try {
            Instant baseline = row.lastRunAt != null ? row.lastRunAt : row.createdAt;
            ZonedDateTime next = CronExpression.parse(row.cronExpression)
                    .next(ZonedDateTime.ofInstant(baseline, ZoneOffset.UTC));
            return next == null ? null : next.toInstant();
        } catch (RuntimeException e) {
            return null;
        }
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

    private String requireCron(String expression) {
        if (expression == null || expression.isBlank()) {
            throw new IllegalArgumentException("cronExpression 不能为空");
        }
        String trimmed = expression.trim();
        try {
            CronExpression parsed = CronExpression.parse(trimmed);
            ZonedDateTime first = parsed.next(ZonedDateTime.now(ZoneOffset.UTC));
            if (first == null) {
                throw new IllegalArgumentException("cronExpression 没有未来执行时间");
            }
            if (pollIntervalMs > 0) {
                ZonedDateTime second = parsed.next(first);
                if (second != null && Duration.between(first, second).toMillis() < pollIntervalMs) {
                    throw new IllegalArgumentException("cronExpression 执行频率不能快于调度轮询间隔（" + pollIntervalMs + "ms）");
                }
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("cronExpression 无效：" + e.getMessage());
        }
        return trimmed;
    }

    private static Map<String, Object> snapshot(ScheduledTaskRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", row.name);
        out.put("sessionId", row.sessionId);
        out.put("cronExpression", row.cronExpression);
        out.put("prompt", row.prompt);
        out.put("promptTemplateId", row.promptTemplateId);
        out.put("promptVersionNo", row.promptVersionNo);
        out.put("promptVariables", PromptTemplateService.parseVariableValues(row.promptVariablesJson));
        out.put("pushChannelType", row.pushChannelType);
        out.put("pushChannelKey", row.pushChannelKey);
        out.put("pushTarget", row.pushTarget);
        out.put("enabled", row.enabled);
        return out;
    }
}
