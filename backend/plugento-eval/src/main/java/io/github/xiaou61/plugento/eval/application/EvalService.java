package io.github.xiaou61.plugento.eval.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Texts;
import io.github.xiaou61.plugento.eval.persistence.EvalCaseMapper;
import io.github.xiaou61.plugento.eval.persistence.EvalCaseRow;
import io.github.xiaou61.plugento.eval.persistence.EvalDatasetMapper;
import io.github.xiaou61.plugento.eval.persistence.EvalDatasetRow;
import io.github.xiaou61.plugento.eval.persistence.EvalResultMapper;
import io.github.xiaou61.plugento.eval.persistence.EvalResultRow;
import io.github.xiaou61.plugento.eval.persistence.EvalRunMapper;
import io.github.xiaou61.plugento.eval.persistence.EvalRunRow;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.eval.EvalApi;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Agent 评测中心：评测集与用例管理 + 逐用例真实发起 Run 并统计通过率/平均耗时。 */
@Service
public class EvalService implements EvalApi, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(EvalService.class);
    private static final Set<String> MATCH_MODES = Set.of("CONTAINS", "EXACT", "REGEX");
    private static final long CASE_TIMEOUT_MS = 120_000;
    private static final long POLL_INTERVAL_MS = 400;

    private final EvalDatasetMapper datasetMapper;
    private final EvalCaseMapper caseMapper;
    private final EvalRunMapper runMapper;
    private final EvalResultMapper resultMapper;
    private final ChatApi chatApi;
    private final AgentProfileApi agentProfileApi;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public EvalService(EvalDatasetMapper datasetMapper, EvalCaseMapper caseMapper, EvalRunMapper runMapper,
            EvalResultMapper resultMapper, ChatApi chatApi, AgentProfileApi agentProfileApi) {
        this.datasetMapper = datasetMapper;
        this.caseMapper = caseMapper;
        this.runMapper = runMapper;
        this.resultMapper = resultMapper;
        this.chatApi = chatApi;
        this.agentProfileApi = agentProfileApi;
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }

    // ---------- 评测集 ----------

    @Override
    public PageResult<DatasetView> listDatasets(long workspaceId, PageQuery query) {
        List<DatasetView> items = datasetMapper.list(workspaceId, query.offset(), query.size()).stream()
                .map(this::toDatasetView).toList();
        return PageResult.of(items, datasetMapper.count(workspaceId), query);
    }

    @Override
    public DatasetView getDataset(long workspaceId, long id) {
        return toDatasetView(requireDataset(workspaceId, id));
    }

    @Override
    @Transactional
    public DatasetView createDataset(long workspaceId, long userId, DatasetInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        requireAgent(workspaceId, input.agentProfileId());
        Instant now = Instant.now();
        EvalDatasetRow row = new EvalDatasetRow();
        row.workspaceId = workspaceId;
        row.name = requireText(input.name(), "name", 120);
        row.description = trimToNull(input.description(), 500);
        row.agentProfileId = input.agentProfileId();
        row.createdBy = userId;
        row.createdAt = now;
        row.updatedAt = now;
        datasetMapper.insert(row);
        DatasetView view = toDatasetView(row);
        AuditChanges.record("eval-dataset", null, snapshot(view));
        return view;
    }

    @Override
    @Transactional
    public DatasetView updateDataset(long workspaceId, long id, DatasetInput input) {
        EvalDatasetRow row = requireDataset(workspaceId, id);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        requireAgent(workspaceId, input.agentProfileId());
        DatasetView before = toDatasetView(row);
        row.name = requireText(input.name(), "name", 120);
        row.description = trimToNull(input.description(), 500);
        row.agentProfileId = input.agentProfileId();
        row.updatedAt = Instant.now();
        datasetMapper.update(row);
        DatasetView after = toDatasetView(row);
        AuditChanges.record("eval-dataset", snapshot(before), snapshot(after));
        return after;
    }

    @Override
    @Transactional
    public void deleteDataset(long workspaceId, long id) {
        EvalDatasetRow row = requireDataset(workspaceId, id);
        resultMapper.deleteByDataset(workspaceId, id);
        runMapper.deleteByDataset(workspaceId, id);
        caseMapper.deleteByDataset(workspaceId, id);
        datasetMapper.delete(id, workspaceId);
        AuditChanges.record("eval-dataset", snapshot(toDatasetView(row)), null);
    }

    private void requireAgent(long workspaceId, Long agentProfileId) {
        if (agentProfileId == null) {
            throw new IllegalArgumentException("agentProfileId 不能为空");
        }
        AgentProfileApi.AgentProfileView agent = agentProfileApi.get(workspaceId, agentProfileId);
        if (agent == null || !agent.enabled()) {
            throw new IllegalArgumentException("Agent 不存在或已停用：" + agentProfileId);
        }
    }

    private EvalDatasetRow requireDataset(long workspaceId, long id) {
        return datasetMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("评测集不存在：" + id));
    }

    private DatasetView toDatasetView(EvalDatasetRow row) {
        return new DatasetView(row.id, row.name, row.description, row.agentProfileId,
                caseMapper.count(row.workspaceId, row.id), row.createdBy, row.createdAt, row.updatedAt);
    }

    private static Map<String, Object> snapshot(DatasetView view) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("name", view.name());
        snap.put("description", view.description());
        snap.put("agentProfileId", view.agentProfileId());
        return snap;
    }

    // ---------- 用例 ----------

    @Override
    public List<CaseView> listCases(long workspaceId, long datasetId) {
        requireDataset(workspaceId, datasetId);
        return caseMapper.list(workspaceId, datasetId).stream().map(EvalService::toCaseView).toList();
    }

    @Override
    @Transactional
    public CaseView createCase(long workspaceId, long datasetId, CaseInput input) {
        requireDataset(workspaceId, datasetId);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        EvalCaseRow row = new EvalCaseRow();
        row.datasetId = datasetId;
        row.workspaceId = workspaceId;
        fillCase(row, input);
        row.createdAt = Instant.now();
        caseMapper.insert(row);
        CaseView view = toCaseView(row);
        AuditChanges.record("eval-case", null, caseSnapshot(view));
        return view;
    }

    @Override
    @Transactional
    public CaseView updateCase(long workspaceId, long datasetId, long caseId, CaseInput input) {
        EvalCaseRow row = caseMapper.find(caseId, workspaceId, datasetId)
                .orElseThrow(() -> new NotFoundException("评测用例不存在：" + caseId));
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        CaseView before = toCaseView(row);
        fillCase(row, input);
        caseMapper.update(row);
        CaseView after = toCaseView(row);
        AuditChanges.record("eval-case", caseSnapshot(before), caseSnapshot(after));
        return after;
    }

    @Override
    @Transactional
    public void deleteCase(long workspaceId, long datasetId, long caseId) {
        EvalCaseRow row = caseMapper.find(caseId, workspaceId, datasetId)
                .orElseThrow(() -> new NotFoundException("评测用例不存在：" + caseId));
        caseMapper.delete(caseId, workspaceId, datasetId);
        AuditChanges.record("eval-case", caseSnapshot(toCaseView(row)), null);
    }

    private static void fillCase(EvalCaseRow row, CaseInput input) {
        String inputText = requireText(input.input(), "input", 4000);
        String expected = requireText(input.expected(), "expected", 4000);
        String mode = input.matchMode() == null || input.matchMode().isBlank()
                ? "CONTAINS" : input.matchMode().trim().toUpperCase(Locale.ROOT);
        if (!MATCH_MODES.contains(mode)) {
            throw new IllegalArgumentException("matchMode 仅支持 CONTAINS / EXACT / REGEX");
        }
        if ("REGEX".equals(mode)) {
            try {
                Pattern.compile(expected);
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("expected 不是合法正则表达式：" + e.getDescription());
            }
        }
        row.name = input.name() == null || input.name().isBlank()
                ? "用例 " + inputText.substring(0, Math.min(20, inputText.length())) : requireText(input.name(), "name", 120);
        row.inputText = inputText;
        row.expectedText = expected;
        row.matchMode = mode;
    }

    private static CaseView toCaseView(EvalCaseRow row) {
        return new CaseView(row.id, row.datasetId, row.name, row.inputText, row.expectedText, row.matchMode);
    }

    private static Map<String, Object> caseSnapshot(CaseView view) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("name", view.name());
        snap.put("input", view.input());
        snap.put("expected", view.expected());
        snap.put("matchMode", view.matchMode());
        return snap;
    }

    // ---------- 运行 ----------

    @Override
    public RunView startRun(long workspaceId, long userId, long datasetId) {
        EvalDatasetRow dataset = requireDataset(workspaceId, datasetId);
        requireAgent(workspaceId, dataset.agentProfileId);
        List<EvalCaseRow> cases = caseMapper.list(workspaceId, datasetId);
        if (cases.isEmpty()) {
            throw new IllegalArgumentException("评测集没有用例，请先添加用例");
        }
        Instant now = Instant.now();
        EvalRunRow run = new EvalRunRow();
        run.workspaceId = workspaceId;
        run.datasetId = datasetId;
        run.datasetName = dataset.name;
        run.agentProfileId = dataset.agentProfileId;
        run.triggeredBy = userId;
        run.status = "PENDING";
        run.totalCases = cases.size();
        run.passedCases = 0;
        run.createdAt = now;
        runMapper.insert(run);
        executor.submit(() -> executeSafely(workspaceId, run.id, userId));
        return toRunView(run, List.of());
    }

    @Override
    public PageResult<RunSummary> listRuns(long workspaceId, Long datasetId, PageQuery query) {
        List<RunSummary> items = runMapper.list(workspaceId, datasetId, query.offset(), query.size()).stream()
                .map(EvalService::toRunSummary).toList();
        return PageResult.of(items, runMapper.count(workspaceId, datasetId), query);
    }

    @Override
    public RunView getRun(long workspaceId, long runId) {
        EvalRunRow run = runMapper.find(runId, workspaceId)
                .orElseThrow(() -> new NotFoundException("评测运行不存在：" + runId));
        return toRunView(run, resultMapper.listByRun(runId));
    }

    private void executeSafely(long workspaceId, long runId, long userId) {
        EvalRunRow run = null;
        try {
            run = runMapper.find(runId, workspaceId).orElse(null);
            if (run == null) {
                return;
            }
            Instant started = Instant.now();
            run.status = "RUNNING";
            run.startedAt = started;
            runMapper.update(run);
            EvalDatasetRow dataset = requireDataset(workspaceId, run.datasetId);
            List<EvalCaseRow> cases = caseMapper.list(workspaceId, run.datasetId);
            int passed = 0;
            long totalLatency = 0;
            for (EvalCaseRow evalCase : cases) {
                long caseStart = System.currentTimeMillis();
                long sessionId = -1;
                String actual = "";
                String error = null;
                boolean pass = false;
                try {
                    long session = chatApi.createSession(workspaceId, userId,
                            truncate("评测「" + dataset.name + "」· " + evalCase.name, 120),
                            dataset.agentProfileId).id();
                    sessionId = session;
                    io.github.xiaou61.plugento.kernel.api.chat.RunView child = chatApi.startRun(workspaceId, userId, session, evalCase.inputText, List.of(), null);
                    long deadline = System.currentTimeMillis() + CASE_TIMEOUT_MS;
                    String status;
                    while (true) {
                        if (System.currentTimeMillis() > deadline) {
                            try {
                                chatApi.cancelRun(workspaceId, userId, child.id());
                            } catch (RuntimeException ignored) {
                                // 已结束
                            }
                            error = "评测用例超时（" + (CASE_TIMEOUT_MS / 1000) + " 秒）";
                            break;
                        }
                        io.github.xiaou61.plugento.kernel.api.chat.RunView current = chatApi.getRun(workspaceId, userId, child.id());
                        status = current.status();
                        if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                            if ("COMPLETED".equals(status)) {
                                actual = lastAssistantMessage(workspaceId, userId, session, child.id());
                                pass = matches(actual, evalCase.expectedText, evalCase.matchMode);
                            } else {
                                error = current.errorMessage() == null || current.errorMessage().isBlank()
                                        ? "子运行 " + status : current.errorMessage();
                            }
                            break;
                        }
                        Thread.sleep(POLL_INTERVAL_MS);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    error = "评测被中断";
                } catch (RuntimeException e) {
                    error = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 900);
                } finally {
                    if (sessionId > 0) {
                        try {
                            chatApi.deleteSession(workspaceId, userId, sessionId);
                        } catch (RuntimeException ignored) {
                            // 清理失败不影响评测结果
                        }
                    }
                }
                long latency = System.currentTimeMillis() - caseStart;
                totalLatency += latency;
                if (pass) {
                    passed++;
                }
                EvalResultRow result = new EvalResultRow();
                result.runId = runId;
                result.caseId = evalCase.id;
                result.caseName = evalCase.name;
                result.inputText = evalCase.inputText;
                result.expectedText = evalCase.expectedText;
                result.actualText = truncate(actual, 20000);
                result.passed = pass;
                result.latencyMs = latency;
                result.errorMessage = error == null ? null : truncate(error, 900);
                result.createdAt = Instant.now();
                resultMapper.insert(result);
                run.passedCases = passed;
                runMapper.update(run);
            }
            run.status = "COMPLETED";
            run.totalCases = cases.size();
            run.passedCases = passed;
            run.avgLatencyMs = cases.isEmpty() ? 0L : totalLatency / cases.size();
            run.finishedAt = Instant.now();
            runMapper.update(run);
        } catch (RuntimeException e) {
            log.warn("评测运行失败（run={}）：{}", runId, e.getMessage());
            if (run != null) {
                run.status = "FAILED";
                run.errorMessage = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 900);
                run.finishedAt = Instant.now();
                runMapper.update(run);
            }
        }
    }

    private String lastAssistantMessage(long workspaceId, long userId, long sessionId, long runId) {
        List<MessageView> messages = chatApi.getSession(workspaceId, userId, sessionId).messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageView message = messages.get(i);
            if ("ASSISTANT".equals(message.role()) && (message.runId() == null || message.runId() == runId)) {
                return message.content() == null ? "" : message.content();
            }
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("ASSISTANT".equals(messages.get(i).role())) {
                return messages.get(i).content() == null ? "" : messages.get(i).content();
            }
        }
        return "";
    }

    static boolean matches(String actual, String expected, String matchMode) {
        String text = actual == null ? "" : actual;
        if ("EXACT".equalsIgnoreCase(matchMode)) {
            return text.trim().equals(expected == null ? "" : expected.trim());
        }
        if ("REGEX".equalsIgnoreCase(matchMode)) {
            return Pattern.compile(expected == null ? "" : expected, Pattern.DOTALL).matcher(text).find();
        }
        return text.toLowerCase(Locale.ROOT).contains((expected == null ? "" : expected).toLowerCase(Locale.ROOT));
    }

    private RunView toRunView(EvalRunRow row, List<EvalResultRow> results) {
        List<ResultView> resultViews = results.stream().map(r -> new ResultView(
                r.caseId == null ? 0L : r.caseId, r.caseName, r.inputText, r.expectedText,
                r.actualText == null ? "" : r.actualText, Boolean.TRUE.equals(r.passed),
                r.latencyMs == null ? 0L : r.latencyMs, r.errorMessage)).toList();
        return new RunView(row.id, row.datasetId, row.datasetName == null ? "" : row.datasetName,
                row.agentProfileId == null ? 0L : row.agentProfileId,
                row.triggeredBy == null ? 0L : row.triggeredBy, row.status,
                row.totalCases == null ? 0 : row.totalCases, row.passedCases == null ? 0 : row.passedCases,
                row.avgLatencyMs, row.errorMessage, row.createdAt, row.startedAt, row.finishedAt, resultViews);
    }

    private static RunSummary toRunSummary(EvalRunRow row) {
        return new RunSummary(row.id, row.datasetId, row.datasetName == null ? "" : row.datasetName,
                row.agentProfileId == null ? 0L : row.agentProfileId,
                row.triggeredBy == null ? 0L : row.triggeredBy, row.status,
                row.totalCases == null ? 0 : row.totalCases, row.passedCases == null ? 0 : row.passedCases,
                row.avgLatencyMs, row.errorMessage, row.createdAt, row.startedAt, row.finishedAt);
    }

    private static String requireText(String value, String field, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty() || text.length() > maxLength) {
            throw new IllegalArgumentException(field + " 不能为空且不超过 " + maxLength + " 字符");
        }
        return text;
    }

    private static String trimToNull(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.isEmpty()) {
            return null;
        }
        return text.length() > maxLength ? text.substring(0, maxLength) : text;
    }

    private static String truncate(String value, int max) {
        return Texts.truncate(value == null ? "" : value, max);
    }
}
