package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.trigger.TriggerDispatchApi;
import io.github.xiaou61.plugento.kernel.cluster.ClusterLock;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskMapper;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskRow;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 定时触发器调度器：轮询 enabled 的 scheduled_tasks，到期用创建者身份向绑定会话发起 Run。 */
@Component
public class ScheduledTaskScheduler implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ScheduledTaskScheduler.class);

    private final ScheduledTaskMapper taskMapper;
    private final ChatApi chatApi;
    private final TriggerDispatchApi triggerDispatch;
    private final PromptTemplateApi promptTemplateApi;
    private final PushDeliveryService pushService;
    private final ClusterLock clusterLock;
    private final long pollIntervalMs;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "plugento-scheduled-tasks");
        thread.setDaemon(true);
        return thread;
    });

    public ScheduledTaskScheduler(ScheduledTaskMapper taskMapper, ChatApi chatApi,
            TriggerDispatchApi triggerDispatch, PromptTemplateApi promptTemplateApi,
            PushDeliveryService pushService, ClusterLock clusterLock,
            @Value("${plugento.scheduled-tasks.poll-interval-ms:15000}") long pollIntervalMs) {
        this.taskMapper = taskMapper;
        this.chatApi = chatApi;
        this.triggerDispatch = triggerDispatch;
        this.promptTemplateApi = promptTemplateApi;
        this.pushService = pushService;
        this.clusterLock = clusterLock;
        this.pollIntervalMs = pollIntervalMs;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (pollIntervalMs <= 0) {
            return;
        }
        executor.scheduleWithFixedDelay(this::tick, pollIntervalMs, pollIntervalMs, TimeUnit.MILLISECONDS);
    }

    private void tick() {
        ClusterLock.Lease lease = clusterLock.tryLock("scheduled-tasks:tick", 30_000L);
        if (lease == null) {
            return; // 其他实例正在执行本轮扫描
        }
        try (lease) {
            runDue(Instant.now());
        } catch (RuntimeException e) {
            log.warn("定时触发器轮询失败：{}", e.getMessage());
        }
    }

    /** 执行所有已到期任务，返回本次触发的数量（测试可直接调用）。 */
    public int runDue(Instant now) {
        int fired = 0;
        for (ScheduledTaskRow task : taskMapper.listEnabled()) {
            if (task.enabled == null || !task.enabled) {
                continue;
            }
            Instant next = ScheduledTaskService.nextRunAt(task);
            if (next == null || next.isAfter(now)) {
                continue;
            }
            if (taskMapper.claimRun(task.id, task.lastRunAt, now, now) == 0) {
                continue; // 另一个副本已先 claim
            }
            if (fireTask(task, now)) {
                fired++;
            }
        }
        return fired;
    }

    /**
     * 任务中心手动重跑（ADR-0091）：立即以创建者身份触发一次定时任务（不改 cron 与下次自然触发水位语义，
     * 仍通过 claimRun 与其他副本互斥）。返回是否成功发起。
     */
    public boolean fireNow(long workspaceId, long taskId) {
        ScheduledTaskRow task = taskMapper.find(taskId, workspaceId)
                .orElseThrow(() -> new NotFoundException("定时触发器不存在：" + taskId));
        if (task.enabled != null && !task.enabled) {
            throw new IllegalArgumentException("定时任务已停用，请先启用后再执行");
        }
        Instant now = Instant.now();
        if (taskMapper.claimRun(task.id, task.lastRunAt, now, now) == 0) {
            return false;
        }
        return fireTask(task, now);
    }

    private boolean fireTask(ScheduledTaskRow task, Instant now) {
        try {
            RunView started = triggerDispatch.startRun(
                    task.workspaceId, task.createdBy, task.sessionId, renderPrompt(task), "scheduled-task");
            recordTerminalResult(task, started, now);
            return true;
        } catch (NotFoundException e) {
            String message = e.getMessage() == null ? "关联会话已不存在" : e.getMessage();
            taskMapper.disable(task.id, message.length() > 1000 ? message.substring(0, 1000) : message, now);
            log.warn("定时任务 {} 的关联会话已不存在，已停用：{}", task.id, message);
            return false;
        } catch (RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            taskMapper.setLastError(task.id, message.length() > 1000 ? message.substring(0, 1000) : message, now);
            log.warn("定时任务 {} 触发失败：{}", task.id, message);
            return false;
        }
    }

    /** 触发时渲染：引用模板按线上/固定版本 + 变量值渲染，纯文本也支持 {{> key}} 与 {{date}} 等内置变量。 */
    private String renderPrompt(ScheduledTaskRow task) {
        Map<String, String> context = new HashMap<>();
        context.put("date", LocalDate.now().toString());
        context.put("datetime", Utils.nowDateTimeText());
        Map<String, String> values = PromptTemplateService.parseVariableValues(task.promptVariablesJson);
        if (task.promptTemplateId != null) {
            return promptTemplateApi.renderTemplate(task.workspaceId, task.promptTemplateId, task.promptVersionNo,
                    values, context);
        }
        return promptTemplateApi.renderText(task.workspaceId, task.prompt, values, context);
    }

    private void recordTerminalResult(ScheduledTaskRow task, RunView run, Instant now) {
        if (run == null) {
            return;
        }
        if (!isTerminal(run.status())) {
            Thread.ofVirtual().name("plugento-scheduled-task-watch-" + task.id).start(() -> watchRun(task, run.id()));
            return;
        }
        applyTerminal(task, run, now);
    }

    private void watchRun(ScheduledTaskRow task, long runId) {
        for (int i = 0; i < 600; i++) {
            try {
                Thread.sleep(1000);
                RunView current = chatApi.getRun(task.workspaceId, task.createdBy, runId);
                if (current != null && isTerminal(current.status())) {
                    applyTerminal(task, current, Instant.now());
                    return;
                }
            } catch (NotFoundException e) {
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                log.debug("查询定时任务 Run {} 状态失败：{}", runId, e.getMessage());
            }
        }
    }

    private void applyTerminal(ScheduledTaskRow task, RunView run, Instant now) {
        Instant finishedAt = run.finishedAt() != null ? run.finishedAt() : now;
        String error = run.errorMessage();
        if (error == null && "FAILED".equals(run.status())) {
            error = "Run FAILED";
        }
        if (error != null) {
            error = Utils.truncate(error, 1000);
        }
        taskMapper.setResult(task.id, finishedAt, error, now);
        boolean emailPush = "email".equals(task.pushChannelType);
        if (task.pushChannelType != null && !task.pushChannelType.isBlank()
                && (emailPush || (task.pushChannelKey != null && !task.pushChannelKey.isBlank()))
                && task.pushTarget != null && !task.pushTarget.isBlank()) {
            String content = buildPushContent(task, run);
            Thread.ofVirtual().name("plugento-push-" + task.id).start(() -> {
                try {
                    pushService.deliver(task.workspaceId, "scheduled-task", task.id, task.pushChannelType,
                            task.pushChannelKey, task.pushTarget, content);
                } catch (RuntimeException e) {
                    log.warn("定时任务 {} 推送投递失败：{}", task.id, e.getMessage());
                }
            });
        }
    }

    /** 定时汇报文本：任务名 + 终态 + 最终助手回复（或错误信息），截断到 2000 字符。 */
    private String buildPushContent(ScheduledTaskRow task, RunView run) {
        StringBuilder text = new StringBuilder();
        text.append("【定时任务】").append(task.name).append('\n');
        text.append("状态：").append(run.status()).append('\n');
        String summary = null;
        if ("COMPLETED".equals(run.status())) {
            summary = lastAssistantMessage(task);
        } else if (run.errorMessage() != null && !run.errorMessage().isBlank()) {
            summary = run.errorMessage();
        }
        if (summary != null && !summary.isBlank()) {
            text.append(Utils.truncate(summary, 1500));
        }
        return Utils.truncate(text.toString(), 2000);
    }

    private String lastAssistantMessage(ScheduledTaskRow task) {
        try {
            List<MessageView> messages = chatApi.getSession(task.workspaceId, task.createdBy, task.sessionId)
                    .messages();
            for (int i = messages.size() - 1; i >= 0; i--) {
                MessageView message = messages.get(i);
                if ("ASSISTANT".equals(message.role()) && message.content() != null
                        && !message.content().isBlank()) {
                    return message.content();
                }
            }
        } catch (RuntimeException e) {
            log.debug("读取定时任务会话输出失败（task={}）：{}", task.id, e.getMessage());
        }
        return null;
    }

    private static boolean isTerminal(String status) {
        return "COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status);
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
