package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.Map;

/** 管理端定时触发器：按 cron 周期自动向会话发起 Run。 */
public interface ScheduledTaskApi {

    record ScheduledTaskView(
            long id,
            long sessionId,
            String name,
            String cronExpression,
            String prompt,
            boolean enabled,
            long createdBy,
            Instant lastRunAt,
            String lastError,
            Instant nextRunAt,
            Instant createdAt,
            Instant updatedAt,
            Long promptTemplateId,
            Integer promptVersionNo,
            Map<String, String> promptVariables,
            String pushChannelType,
            String pushChannelKey,
            String pushTarget) {
        public ScheduledTaskView {
            promptVariables = promptVariables == null ? Map.of() : Map.copyOf(promptVariables);
        }
    }

    /** promptTemplateId：null=不修改（更新时）、0=清除引用改回文本提示词、>0=引用提示词模板（此时 prompt 可空）。 */
    record ScheduledTaskInput(String name, Long sessionId, String cronExpression, String prompt, Boolean enabled,
            Long promptTemplateId, Integer promptVersionNo, Map<String, String> promptVariables,
            String pushChannelType, String pushChannelKey, String pushTarget) {}

    PageResult<ScheduledTaskView> list(long workspaceId, PageQuery query);

    ScheduledTaskView create(long workspaceId, long userId, ScheduledTaskInput input);

    ScheduledTaskView update(long workspaceId, long id, ScheduledTaskInput input);

    void delete(long workspaceId, long id);
}
