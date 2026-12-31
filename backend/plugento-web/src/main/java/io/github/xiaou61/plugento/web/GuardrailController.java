package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.guardrail.GuardrailApi;
import jakarta.servlet.http.HttpServletRequest;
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

/** 管理端安全护栏与 DLP 策略接口（ADR-0092）；总开关/PII/不可信边界在平台设置 guardrails 分组。 */
@RestController
@RequestMapping("/api/v1/admin/guardrails")
public class GuardrailController {

    private final GuardrailApi guardrailApi;

    public GuardrailController(GuardrailApi guardrailApi) {
        this.guardrailApi = guardrailApi;
    }

    @GetMapping("/policies")
    public PageResult<GuardrailApi.PolicyView> listPolicies(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return guardrailApi.listPolicies(user.workspaceId(), new PageQuery(page, size));
    }

    @AuditAction(action = "guardrail.policy.create", description = "新建安全护栏策略", targetType = "guardrail-policy")
    @PostMapping("/policies")
    public GuardrailApi.PolicyView createPolicy(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody GuardrailApi.PolicyInput input,
            HttpServletRequest http) {
        GuardrailApi.PolicyView view = guardrailApi.createPolicy(user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "guardrail.policy.update", description = "修改安全护栏策略", targetType = "guardrail-policy")
    @PutMapping("/policies/{id}")
    public GuardrailApi.PolicyView updatePolicy(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody GuardrailApi.PolicyInput input,
            HttpServletRequest http) {
        GuardrailApi.PolicyView view = guardrailApi.updatePolicy(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "guardrail.policy.delete", description = "删除安全护栏策略", targetType = "guardrail-policy")
    @DeleteMapping("/policies/{id}")
    public void deletePolicy(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        guardrailApi.deletePolicy(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
    }
}
