package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobApi;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端统一后台任务中心接口（ADR-0091）：聚合查询、汇总与手动重试/重跑。 */
@RestController
@RequestMapping("/api/v1/admin/jobs")
public class BackgroundJobController {

    private final BackgroundJobApi jobApi;

    public BackgroundJobController(BackgroundJobApi jobApi) {
        this.jobApi = jobApi;
    }

    @GetMapping
    public PageResult<BackgroundJobApi.JobView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return jobApi.list(user.workspaceId(), source, status, new PageQuery(page, size));
    }

    @GetMapping("/summary")
    public BackgroundJobApi.JobSummary summary(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return jobApi.summary(user.workspaceId());
    }

    @GetMapping("/{source}/{sourceId}")
    public BackgroundJobApi.JobView get(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String source,
            @PathVariable long sourceId) {
        return jobApi.get(user.workspaceId(), source + ":" + sourceId);
    }

    @AuditAction(action = "job.retry", description = "重试后台任务", targetType = "background-job")
    @PostMapping("/{source}/{sourceId}/retry")
    public BackgroundJobApi.JobView retry(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String source,
            @PathVariable long sourceId,
            HttpServletRequest http) {
        BackgroundJobApi.JobView view = jobApi.retry(user.workspaceId(), user.userId(), source + ":" + sourceId);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, view.key());
        return view;
    }
}
