package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.PushDeliveryApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.eval.EvalApi;
import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobApi;
import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobHandler;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import io.github.xiaou61.plugento.kernel.persistence.BackgroundJobMapper;
import io.github.xiaou61.plugento.kernel.persistence.BackgroundJobRow;
import io.github.xiaou61.plugento.kernel.persistence.OutboundWebhookDeliveryRow;
import io.github.xiaou61.plugento.kernel.persistence.OutboundWebhookMapper;
import io.github.xiaou61.plugento.kernel.persistence.PushDeliveryMapper;
import io.github.xiaou61.plugento.kernel.persistence.PushDeliveryRow;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskMapper;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 统一后台任务中心（ADR-0091）：通用 {@code background_jobs} 台账的幂等入队/退避重试/死信，
 * 并聚合定时任务、出站 Webhook、推送投递、评测运行、工作流运行的最近执行历史供管理端统一查看与重试。
 */
@Service
public class BackgroundJobService implements BackgroundJobApi {

    private static final Logger log = LoggerFactory.getLogger(BackgroundJobService.class);
    private static final List<String> SOURCES = List.of("job", "scheduled", "outbound", "push", "eval", "workflow");
    private static final int SOURCE_LIMIT = 200;
    private static final int PLAYGROUND_SCAN_BATCH = 20;

    private final BackgroundJobMapper jobMapper;
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final OutboundWebhookMapper outboundWebhookMapper;
    private final PushDeliveryMapper pushDeliveryMapper;
    private final PushDeliveryApi pushDeliveryApi;
    private final PlatformSettingsApi settingsApi;
    private final ObjectProvider<EvalApi> evalApiProvider;
    private final ObjectProvider<WorkflowApi> workflowApiProvider;
    private final ObjectProvider<ScheduledTaskScheduler> scheduledTaskSchedulerProvider;
    private final ObjectProvider<BackgroundJobHandler> handlerProvider;
    private final int pushMaxAttempts;

    public BackgroundJobService(BackgroundJobMapper jobMapper, ScheduledTaskMapper scheduledTaskMapper,
            OutboundWebhookMapper outboundWebhookMapper, PushDeliveryMapper pushDeliveryMapper,
            PushDeliveryApi pushDeliveryApi, PlatformSettingsApi settingsApi,
            ObjectProvider<EvalApi> evalApiProvider, ObjectProvider<WorkflowApi> workflowApiProvider,
            ObjectProvider<ScheduledTaskScheduler> scheduledTaskSchedulerProvider,
            ObjectProvider<BackgroundJobHandler> handlerProvider,
            @Value("${plugento.push.max-attempts:3}") int pushMaxAttempts) {
        this.jobMapper = jobMapper;
        this.scheduledTaskMapper = scheduledTaskMapper;
        this.outboundWebhookMapper = outboundWebhookMapper;
        this.pushDeliveryMapper = pushDeliveryMapper;
        this.pushDeliveryApi = pushDeliveryApi;
        this.settingsApi = settingsApi;
        this.evalApiProvider = evalApiProvider;
        this.workflowApiProvider = workflowApiProvider;
        this.scheduledTaskSchedulerProvider = scheduledTaskSchedulerProvider;
        this.handlerProvider = handlerProvider;
        this.pushMaxAttempts = Math.max(1, pushMaxAttempts);
    }

    // ---------- 查询 ----------

    @Override
    public PageResult<JobView> list(long workspaceId, String source, String status, PageQuery query) {
        PageQuery page = query == null ? new PageQuery(1, 10) : query;
        String sourceFilter = normalizeSource(source);
        String statusFilter = normalizeStatus(status);
        List<JobView> all = collectAll(workspaceId, sourceFilter, statusFilter);
        return PageResult.slice(all, page);
    }

    @Override
    public JobSummary summary(long workspaceId) {
        List<JobView> all = collectAll(workspaceId, null, null);
        long pending = 0;
        long running = 0;
        long failed = 0;
        long dead = 0;
        long succeeded = 0;
        long scheduled = 0;
        for (JobView view : all) {
            switch (view.status() == null ? "" : view.status()) {
                case "PENDING" -> pending++;
                case "RUNNING" -> running++;
                case "FAILED" -> failed++;
                case "DEAD" -> dead++;
                case "SUCCEEDED" -> succeeded++;
                case "SCHEDULED" -> scheduled++;
                default -> {
                    // WAITING / CANCELLED / DISABLED 只计入总数
                }
            }
        }
        return new JobSummary(all.size(), pending, running, failed, dead, succeeded, scheduled);
    }

    @Override
    public JobView get(long workspaceId, String key) {
        ParsedKey parsed = parseKey(key);
        for (JobView view : collectSource(workspaceId, parsed.source(), null)) {
            if (view.sourceId() == parsed.id()) {
                return view;
            }
        }
        throw new NotFoundException("后台任务不存在：" + key);
    }

    // ---------- 重试 / 重跑 ----------

    @Override
    public JobView retry(long workspaceId, long actorId, String key) {
        ParsedKey parsed = parseKey(key);
        Instant now = Instant.now();
        return switch (parsed.source()) {
            case "job" -> retryGenericJob(workspaceId, parsed.id(), now);
            case "scheduled" -> retryScheduled(workspaceId, parsed.id());
            case "outbound" -> retryOutbound(workspaceId, parsed.id(), now);
            case "push" -> pushView(pushDeliveryApi.retry(workspaceId, parsed.id()));
            case "eval" -> retryEval(workspaceId, actorId, parsed.id());
            case "workflow" -> retryWorkflow(workspaceId, actorId, parsed.id());
            default -> throw new IllegalArgumentException("不支持的任务来源：" + parsed.source());
        };
    }

    private JobView retryGenericJob(long workspaceId, long id, Instant now) {
        BackgroundJobRow row = jobMapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("后台任务不存在：" + id));
        if (!"FAILED".equals(row.status) && !"DEAD".equals(row.status)) {
            throw new IllegalArgumentException("仅失败或死信的后台任务可重试");
        }
        if (jobMapper.resetForRetry(id, workspaceId, now) == 0) {
            throw new IllegalStateException("任务状态已变化，请刷新后重试");
        }
        return jobMapper.findById(id, workspaceId).map(BackgroundJobService::jobView)
                .orElseThrow(() -> new NotFoundException("后台任务不存在：" + id));
    }

    private JobView retryScheduled(long workspaceId, long id) {
        ScheduledTaskScheduler scheduler = scheduledTaskSchedulerProvider.getIfAvailable();
        if (scheduler == null) {
            throw new IllegalStateException("定时任务调度器不可用");
        }
        boolean fired = scheduler.fireNow(workspaceId, id);
        if (!fired) {
            throw new IllegalStateException("定时任务正在触发或状态冲突，请稍后重试");
        }
        ScheduledTaskRow row = scheduledTaskMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("定时触发器不存在：" + id));
        return scheduledView(row);
    }

    private JobView retryOutbound(long workspaceId, long id, Instant now) {
        OutboundWebhookDeliveryRow row = outboundWebhookMapper.findDelivery(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("出站 Webhook 投递记录不存在：" + id));
        if ("SUCCESS".equalsIgnoreCase(row.status)) {
            throw new IllegalArgumentException("已成功的投递无需重试");
        }
        if ("PENDING".equalsIgnoreCase(row.status)) {
            throw new IllegalArgumentException("投递尚在处理中，无需重试");
        }
        row.status = "PENDING";
        row.attempts = 0;
        row.responseStatus = null;
        row.lastError = null;
        row.deliveredAt = null;
        row.nextAttemptAt = now;
        row.updatedAt = now;
        outboundWebhookMapper.updateDelivery(row);
        return outboundView(row);
    }

    private JobView retryEval(long workspaceId, long actorId, long id) {
        EvalApi evalApi = requireFeatureApi(workspaceId, "eval", evalApiProvider.getIfAvailable(), "评测中心模块未启用");
        EvalApi.RunView run = evalApi.getRun(workspaceId, id);
        EvalApi.RunView started = evalApi.startRun(workspaceId, actorId, run.datasetId());
        return evalView(started);
    }

    private JobView retryWorkflow(long workspaceId, long actorId, long id) {
        WorkflowApi workflowApi = requireFeatureApi(workspaceId, "workflow",
                workflowApiProvider.getIfAvailable(), "工作流编排模块未启用");
        WorkflowApi.WorkflowRunView run = workflowApi.getRun(workspaceId, id);
        WorkflowApi.WorkflowRunView started = workflowApi.startRun(workspaceId, actorId, run.workflowId(),
                run.input(), run.sourceSessionId());
        return workflowView(started);
    }

    private <T> T requireFeatureApi(long workspaceId, String feature, T api, String message) {
        if (api == null || !settingsApi.isFeatureEnabled(workspaceId, feature)) {
            throw new NotFoundException(message);
        }
        return api;
    }

    // ---------- 通用后台任务入队与执行 ----------

    @Override
    public JobView enqueue(long workspaceId, JobInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String jobType = requireText(input.jobType(), "jobType", 64);
        String name = requireText(input.name(), "name", 200);
        String idempotencyKey = Utils.trimToNull(input.idempotencyKey());
        if (idempotencyKey != null && idempotencyKey.length() > 128) {
            throw new IllegalArgumentException("idempotencyKey 长度不能超过 128");
        }
        if (idempotencyKey != null) {
            var existing = jobMapper.findByIdempotencyKey(workspaceId, idempotencyKey);
            if (existing.isPresent()) {
                return jobView(existing.get());
            }
        }
        Instant now = Instant.now();
        BackgroundJobRow row = new BackgroundJobRow();
        row.workspaceId = workspaceId;
        row.jobType = jobType;
        row.name = name;
        row.idempotencyKey = idempotencyKey;
        row.payloadJson = input.payloadJson();
        row.status = "PENDING";
        row.attempts = 0;
        row.maxAttempts = input.maxAttempts() == null ? 3 : Math.max(1, Math.min(10, input.maxAttempts()));
        row.nextRetryAt = input.nextRunAt() == null ? now : input.nextRunAt();
        row.createdAt = now;
        row.updatedAt = now;
        try {
            jobMapper.insert(row);
        } catch (DuplicateKeyException race) {
            if (idempotencyKey != null) {
                return jobMapper.findByIdempotencyKey(workspaceId, idempotencyKey)
                        .map(BackgroundJobService::jobView)
                        .orElseThrow(() -> race);
            }
            throw race;
        }
        return jobView(row);
    }

    /** 调度器入口：认领并执行一批到期的通用后台任务（测试可直接传入 now 推进退避时间）。 */
    public int executeDue(int limit) {
        return executeDue(Instant.now(), limit);
    }

    public int executeDue(Instant now, int limit) {
        int batch = Math.max(1, Math.min(limit <= 0 ? PLAYGROUND_SCAN_BATCH : limit, 100));
        Map<String, BackgroundJobHandler> handlers = handlerMap();
        int processed = 0;
        for (BackgroundJobRow row : jobMapper.listDue(now, batch)) {
            if (jobMapper.claim(row.id, now) == 0) {
                continue;
            }
            processed++;
            int attempts = (row.attempts == null ? 0 : row.attempts) + 1;
            int maxAttempts = row.maxAttempts == null || row.maxAttempts < 1 ? 3 : row.maxAttempts;
            BackgroundJobHandler handler = handlers.get(row.jobType);
            try {
                if (handler == null) {
                    throw new IllegalStateException("未注册任务处理器：" + row.jobType);
                }
                handler.execute(new BackgroundJobHandler.Context(row.id, row.workspaceId, row.jobType,
                        row.payloadJson, attempts));
                jobMapper.finishSuccess(row.id, now);
            } catch (Exception e) {
                String error = Utils.truncate(e.getMessage() == null || e.getMessage().isBlank()
                        ? e.getClass().getSimpleName() : e.getMessage(), 1000);
                if (attempts >= maxAttempts) {
                    jobMapper.finishFailure(row.id, "DEAD", error, null, now, now);
                    log.warn("后台任务进入死信（id={}, type={}）：{}", row.id, row.jobType, error);
                } else {
                    long delaySeconds = Math.min(3600L, 30L << Math.min(attempts - 1, 7));
                    jobMapper.finishFailure(row.id, "PENDING", error, now.plusSeconds(delaySeconds), null, now);
                    log.info("后台任务失败将重试（id={}, type={}, attempt={}/{}）：{}",
                            row.id, row.jobType, attempts, maxAttempts, error);
                }
            }
        }
        return processed;
    }

    private Map<String, BackgroundJobHandler> handlerMap() {
        Map<String, BackgroundJobHandler> out = new HashMap<>();
        handlerProvider.orderedStream().forEach(handler -> {
            if (handler.jobType() != null && !handler.jobType().isBlank()) {
                BackgroundJobHandler existing = out.putIfAbsent(handler.jobType(), handler);
                if (existing != null) {
                    log.warn("后台任务处理器 jobType 重复：{}（忽略后注册的实现）", handler.jobType());
                }
            }
        });
        return out;
    }

    // ---------- 聚合 ----------

    private List<JobView> collectAll(long workspaceId, String source, String status) {
        List<JobView> out = new ArrayList<>();
        if (source == null) {
            for (String each : SOURCES) {
                out.addAll(collectSource(workspaceId, each, status));
            }
        } else {
            out.addAll(collectSource(workspaceId, source, status));
        }
        out.sort(Comparator.comparing(JobView::createdAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(JobView::sourceId, Comparator.reverseOrder())
                .thenComparing(JobView::source));
        return out;
    }

    private List<JobView> collectSource(long workspaceId, String source, String status) {
        List<JobView> items = switch (source) {
            case "job" -> jobSource(workspaceId);
            case "scheduled" -> scheduledSource(workspaceId);
            case "outbound" -> outboundSource(workspaceId);
            case "push" -> pushSource(workspaceId);
            case "eval" -> evalSource(workspaceId);
            case "workflow" -> workflowSource(workspaceId);
            default -> throw new IllegalArgumentException(
                    "source 只支持 job / scheduled / outbound / push / eval / workflow");
        };
        if (status == null) {
            return items;
        }
        return items.stream().filter(item -> status.equalsIgnoreCase(item.status())).toList();
    }

    private List<JobView> jobSource(long workspaceId) {
        return jobMapper.listByWorkspace(workspaceId, null, SOURCE_LIMIT, 0).stream()
                .map(BackgroundJobService::jobView)
                .toList();
    }

    private List<JobView> scheduledSource(long workspaceId) {
        return scheduledTaskMapper.listByWorkspace(workspaceId).stream()
                .map(BackgroundJobService::scheduledView)
                .toList();
    }

    private List<JobView> outboundSource(long workspaceId) {
        return outboundWebhookMapper.listRecentDeliveries(workspaceId, SOURCE_LIMIT).stream()
                .map(BackgroundJobService::outboundView)
                .toList();
    }

    private List<JobView> pushSource(long workspaceId) {
        return pushDeliveryMapper.listRecent(workspaceId, SOURCE_LIMIT).stream()
                .map(this::pushView)
                .toList();
    }

    private List<JobView> evalSource(long workspaceId) {
        EvalApi api = evalApiProvider.getIfAvailable();
        if (api == null || !settingsApi.isFeatureEnabled(workspaceId, "eval")) {
            return List.of();
        }
        try {
            return api.listRuns(workspaceId, null, new PageQuery(1, SOURCE_LIMIT)).items().stream()
                    .map(BackgroundJobService::evalView)
                    .toList();
        } catch (RuntimeException e) {
            log.debug("读取评测运行任务失败：{}", e.getMessage());
            return List.of();
        }
    }

    private List<JobView> workflowSource(long workspaceId) {
        WorkflowApi api = workflowApiProvider.getIfAvailable();
        if (api == null || !settingsApi.isFeatureEnabled(workspaceId, "workflow")) {
            return List.of();
        }
        try {
            return api.listRuns(workspaceId, null, new PageQuery(1, SOURCE_LIMIT)).items().stream()
                    .map(BackgroundJobService::workflowView)
                    .toList();
        } catch (RuntimeException e) {
            log.debug("读取工作流运行任务失败：{}", e.getMessage());
            return List.of();
        }
    }

    // ---------- 统一视图映射 ----------

    private static JobView jobView(BackgroundJobRow row) {
        String status = row.status == null ? "PENDING" : row.status;
        boolean retryable = "FAILED".equals(status) || "DEAD".equals(status);
        return new JobView("job:" + row.id, "job", row.id == null ? 0 : row.id, row.jobType, row.name, status,
                row.attempts == null ? 0 : row.attempts, row.maxAttempts == null ? 3 : row.maxAttempts,
                row.idempotencyKey, row.lastError, row.nextRetryAt, row.startedAt, row.finishedAt,
                row.createdAt, row.updatedAt, retryable);
    }

    private static JobView scheduledView(ScheduledTaskRow row) {
        boolean enabled = row.enabled == null || row.enabled;
        return new JobView("scheduled:" + row.id, "scheduled", row.id == null ? 0 : row.id, "SCHEDULED_TASK",
                row.name, enabled ? "SCHEDULED" : "DISABLED", 0, 1, null, row.lastError,
                ScheduledTaskService.nextRunAt(row), row.lastRunAt, null, row.createdAt, row.updatedAt, enabled);
    }

    private static JobView outboundView(OutboundWebhookDeliveryRow row) {
        String raw = row.status == null ? "PENDING" : row.status.toUpperCase(Locale.ROOT);
        int attempts = row.attempts == null ? 0 : row.attempts;
        int maxAttempts = OutboundWebhookDispatcher.MAX_ATTEMPTS;
        String status = switch (raw) {
            case "SUCCESS" -> "SUCCEEDED";
            case "FAILED" -> attempts >= maxAttempts ? "DEAD" : "FAILED";
            case "PENDING" -> "PENDING";
            default -> raw;
        };
        boolean retryable = "FAILED".equals(raw);
        return new JobView("outbound:" + row.id, "outbound", row.id == null ? 0 : row.id, "OUTBOUND_WEBHOOK",
                row.eventType + " · webhook #" + row.webhookId, status, attempts, maxAttempts, row.eventId,
                row.lastError, row.nextAttemptAt, null, row.deliveredAt, row.createdAt, row.updatedAt, retryable);
    }

    private JobView pushView(PushDeliveryRow row) {
        String raw = row.status == null ? "PENDING" : row.status.toUpperCase(Locale.ROOT);
        int attempts = row.attempts == null ? 0 : row.attempts;
        String status = switch (raw) {
            case "SUCCESS" -> "SUCCEEDED";
            case "FAILED" -> attempts >= pushMaxAttempts ? "DEAD" : "FAILED";
            default -> raw;
        };
        boolean terminal = "SUCCEEDED".equals(status) || "DEAD".equals(status);
        return new JobView("push:" + row.id, "push", row.id == null ? 0 : row.id, "PUSH_DELIVERY",
                row.sourceType + " → " + row.target, status, attempts, pushMaxAttempts, null, row.lastError,
                null, null, terminal ? row.updatedAt : null, row.createdAt, row.updatedAt, "FAILED".equals(raw));
    }

    private JobView pushView(PushDeliveryApi.PushDeliveryView view) {
        String raw = view.status() == null ? "PENDING" : view.status().toUpperCase(Locale.ROOT);
        int attempts = view.attempts();
        String status = switch (raw) {
            case "SUCCESS" -> "SUCCEEDED";
            case "FAILED" -> attempts >= pushMaxAttempts ? "DEAD" : "FAILED";
            default -> raw;
        };
        boolean terminal = "SUCCEEDED".equals(status) || "DEAD".equals(status);
        return new JobView("push:" + view.id(), "push", view.id(), "PUSH_DELIVERY",
                view.sourceType() + " → " + view.target(), status, attempts, pushMaxAttempts, null,
                view.lastError(), null, null, terminal ? view.updatedAt() : null, view.createdAt(),
                view.updatedAt(), "FAILED".equals(raw));
    }

    private static JobView evalView(EvalApi.RunSummary run) {
        String raw = run.status() == null ? "PENDING" : run.status().toUpperCase(Locale.ROOT);
        String status = switch (raw) {
            case "COMPLETED" -> "SUCCEEDED";
            case "FAILED" -> "FAILED";
            default -> raw;
        };
        Instant updatedAt = run.finishedAt() != null ? run.finishedAt()
                : (run.startedAt() != null ? run.startedAt() : run.createdAt());
        boolean retryable = "FAILED".equals(status) || "SUCCEEDED".equals(status);
        return new JobView("eval:" + run.id(), "eval", run.id(), "EVAL_RUN", run.datasetName(), status,
                1, 1, null, run.errorMessage(), null, run.startedAt(), run.finishedAt(),
                run.createdAt(), updatedAt, retryable);
    }

    private static JobView evalView(EvalApi.RunView run) {
        String raw = run.status() == null ? "PENDING" : run.status().toUpperCase(Locale.ROOT);
        String status = switch (raw) {
            case "COMPLETED" -> "SUCCEEDED";
            case "FAILED" -> "FAILED";
            default -> raw;
        };
        Instant updatedAt = run.finishedAt() != null ? run.finishedAt()
                : (run.startedAt() != null ? run.startedAt() : run.createdAt());
        return new JobView("eval:" + run.id(), "eval", run.id(), "EVAL_RUN", run.datasetName(), status,
                1, 1, null, run.errorMessage(), null, run.startedAt(), run.finishedAt(),
                run.createdAt(), updatedAt, "FAILED".equals(status) || "SUCCEEDED".equals(status));
    }

    private static JobView workflowView(WorkflowApi.WorkflowRunView run) {
        String raw = run.status() == null ? "PENDING" : run.status().toUpperCase(Locale.ROOT);
        String status = switch (raw) {
            case "COMPLETED" -> "SUCCEEDED";
            case "WAITING_APPROVAL" -> "WAITING";
            default -> raw;
        };
        Instant updatedAt = run.updatedAt() != null ? run.updatedAt() : run.createdAt();
        boolean retryable = "FAILED".equals(status) || "CANCELLED".equals(status) || "SUCCEEDED".equals(status);
        return new JobView("workflow:" + run.id(), "workflow", run.id(), "WORKFLOW_RUN", run.workflowName(), status,
                1, 1, null, run.errorMessage(), null, run.createdAt(), run.finishedAt(),
                run.createdAt(), updatedAt, retryable);
    }

    // ---------- 工具 ----------

    private record ParsedKey(String source, long id) {}

    private static ParsedKey parseKey(String key) {
        int index = key == null ? -1 : key.indexOf(':');
        if (index <= 0 || index == key.length() - 1) {
            throw new IllegalArgumentException("任务 key 非法：" + key);
        }
        String source = key.substring(0, index).toLowerCase(Locale.ROOT);
        Long id = Utils.parseLongOrNull(key.substring(index + 1));
        if (!SOURCES.contains(source) || id == null || id <= 0) {
            throw new IllegalArgumentException("任务 key 非法：" + key);
        }
        return new ParsedKey(source, id);
    }

    private static String normalizeSource(String source) {
        String value = Utils.trimToNull(source);
        if (value == null || "all".equalsIgnoreCase(value)) {
            return null;
        }
        String normalized = value.toLowerCase(Locale.ROOT);
        if (!SOURCES.contains(normalized)) {
            throw new IllegalArgumentException(
                    "source 只支持 job / scheduled / outbound / push / eval / workflow");
        }
        return normalized;
    }

    private static String normalizeStatus(String status) {
        String value = Utils.trimToNull(status);
        return value == null ? null : value.toUpperCase(Locale.ROOT);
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
}
