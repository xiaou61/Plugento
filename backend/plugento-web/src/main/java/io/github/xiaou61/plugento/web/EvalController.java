package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.eval.EvalApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端 Agent 评测中心接口（features.eval 关闭时 404）。 */
@RestController
@RequestMapping("/api/v1/admin/eval")
public class EvalController {

    private final ObjectProvider<EvalApi> evalApi;
    private final PlatformSettingsApi settingsApi;

    public EvalController(ObjectProvider<EvalApi> evalApi, PlatformSettingsApi settingsApi) {
        this.evalApi = evalApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/datasets")
    public PageResult<EvalApi.DatasetView> listDatasets(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listDatasets(user.workspaceId(), new PageQuery(page, size));
    }

    @GetMapping("/datasets/{id}")
    public EvalApi.DatasetView getDataset(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).getDataset(user.workspaceId(), id);
    }

    @AuditAction(action = "eval.dataset.create", description = "新建评测集", targetType = "eval-dataset")
    @PostMapping("/datasets")
    public EvalApi.DatasetView createDataset(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody EvalApi.DatasetInput input,
            HttpServletRequest http) {
        EvalApi.DatasetView view = api(user.workspaceId()).createDataset(user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "eval.dataset.update", description = "修改评测集", targetType = "eval-dataset")
    @PutMapping("/datasets/{id}")
    public EvalApi.DatasetView updateDataset(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody EvalApi.DatasetInput input,
            HttpServletRequest http) {
        EvalApi.DatasetView view = api(user.workspaceId()).updateDataset(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "eval.dataset.delete", description = "删除评测集", targetType = "eval-dataset")
    @DeleteMapping("/datasets/{id}")
    public ResponseEntity<Void> deleteDataset(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        api(user.workspaceId()).deleteDataset(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/datasets/{id}/cases")
    public List<EvalApi.CaseView> listCases(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).listCases(user.workspaceId(), id);
    }

    @AuditAction(action = "eval.case.create", description = "新增评测用例", targetType = "eval-case")
    @PostMapping("/datasets/{id}/cases")
    public EvalApi.CaseView createCase(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody EvalApi.CaseInput input,
            HttpServletRequest http) {
        EvalApi.CaseView view = api(user.workspaceId()).createCase(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "eval.case.update", description = "修改评测用例", targetType = "eval-case")
    @PutMapping("/datasets/{id}/cases/{caseId}")
    public EvalApi.CaseView updateCase(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable long caseId,
            @RequestBody EvalApi.CaseInput input,
            HttpServletRequest http) {
        EvalApi.CaseView view = api(user.workspaceId()).updateCase(user.workspaceId(), id, caseId, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "eval.case.delete", description = "删除评测用例", targetType = "eval-case")
    @DeleteMapping("/datasets/{id}/cases/{caseId}")
    public ResponseEntity<Void> deleteCase(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable long caseId,
            HttpServletRequest http) {
        api(user.workspaceId()).deleteCase(user.workspaceId(), id, caseId);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(caseId));
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "eval.run.start", description = "运行 Agent 评测", targetType = "eval-run")
    @PostMapping("/datasets/{id}/runs")
    public EvalApi.RunView startRun(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        EvalApi.RunView run = api(user.workspaceId()).startRun(user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(run.id()));
        return run;
    }

    @GetMapping("/runs")
    public PageResult<EvalApi.RunSummary> listRuns(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) Long datasetId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listRuns(user.workspaceId(), datasetId, new PageQuery(page, size));
    }

    @GetMapping("/runs/{id}")
    public EvalApi.RunView getRun(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).getRun(user.workspaceId(), id);
    }

    @GetMapping("/datasets/{id}/export")
    public EvalApi.DatasetExportView exportDataset(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).exportDataset(user.workspaceId(), id);
    }

    @AuditAction(action = "eval.dataset.import", description = "导入评测用例", targetType = "eval-dataset")
    @PostMapping("/datasets/{id}/import")
    public List<EvalApi.CaseView> importCases(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody EvalApi.DatasetImportInput input,
            HttpServletRequest http) {
        List<EvalApi.CaseView> imported = api(user.workspaceId()).importCases(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return imported;
    }

    @GetMapping("/annotations")
    public PageResult<EvalApi.AnnotationView> listAnnotations(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String tag,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listAnnotations(user.workspaceId(), status, tag, new PageQuery(page, size));
    }

    @AuditAction(action = "eval.annotation.create", description = "新建坏例标注", targetType = "eval-annotation")
    @PostMapping("/annotations")
    public EvalApi.AnnotationView createAnnotation(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody EvalApi.AnnotationInput input,
            HttpServletRequest http) {
        EvalApi.AnnotationView view = api(user.workspaceId()).createAnnotation(
                user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "eval.annotation.update", description = "修改坏例标注", targetType = "eval-annotation")
    @PutMapping("/annotations/{id}")
    public EvalApi.AnnotationView updateAnnotation(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody EvalApi.AnnotationUpdateInput input,
            HttpServletRequest http) {
        EvalApi.AnnotationView view = api(user.workspaceId()).updateAnnotation(
                user.workspaceId(), user.userId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "eval.annotation.claim", description = "认领坏例标注", targetType = "eval-annotation")
    @PostMapping("/annotations/{id}/claim")
    public EvalApi.AnnotationView claimAnnotation(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        EvalApi.AnnotationView view = api(user.workspaceId()).claimAnnotation(
                user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "eval.annotation.delete", description = "删除坏例标注", targetType = "eval-annotation")
    @DeleteMapping("/annotations/{id}")
    public ResponseEntity<Void> deleteAnnotation(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        api(user.workspaceId()).deleteAnnotation(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/online/config")
    public EvalApi.OnlineConfigView getOnlineConfig(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).getOnlineConfig(user.workspaceId());
    }

    @AuditAction(action = "eval.online.config", description = "保存在线抽样评测配置", targetType = "eval-online-config")
    @PutMapping("/online/config")
    public EvalApi.OnlineConfigView saveOnlineConfig(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody EvalApi.OnlineConfigInput input,
            HttpServletRequest http) {
        EvalApi.OnlineConfigView view = api(user.workspaceId()).saveOnlineConfig(
                user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(user.workspaceId()));
        return view;
    }

    @GetMapping("/online/samples")
    public PageResult<EvalApi.OnlineSampleView> listOnlineSamples(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listOnlineSamples(user.workspaceId(), status, new PageQuery(page, size));
    }

    @AuditAction(action = "eval.online.scan", description = "手动执行在线抽样评测", targetType = "eval-online-config")
    @PostMapping("/online/scan")
    public EvalApi.OnlineScanResult scanOnline(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "60") int sinceMinutes,
            HttpServletRequest http) {
        EvalApi.OnlineScanResult result = api(user.workspaceId()).scanOnline(user.workspaceId(), sinceMinutes);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(user.workspaceId()));
        return result;
    }

    @AuditAction(action = "eval.experiment.create", description = "创建 A/B 实验", targetType = "eval-experiment")
    @PostMapping("/experiments")
    public EvalApi.ExperimentView startExperiment(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody EvalApi.ExperimentInput input,
            HttpServletRequest http) {
        EvalApi.ExperimentView view = api(user.workspaceId()).startExperiment(
                user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @GetMapping("/experiments")
    public PageResult<EvalApi.ExperimentView> listExperiments(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listExperiments(user.workspaceId(), new PageQuery(page, size));
    }

    @GetMapping("/experiments/{id}")
    public EvalApi.ExperimentView getExperiment(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).getExperiment(user.workspaceId(), id);
    }

    @AuditAction(action = "eval.experiment.delete", description = "删除 A/B 实验", targetType = "eval-experiment")
    @DeleteMapping("/experiments/{id}")
    public ResponseEntity<Void> deleteExperiment(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        api(user.workspaceId()).deleteExperiment(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    private EvalApi api(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "eval")) {
            throw new NotFoundException("评测中心模块未启用");
        }
        EvalApi api = evalApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("评测中心模块未启用");
        }
        return api;
    }
}
