package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端提示词模板库（ADR-0060）：模板 CRUD、版本发布/恢复、引用查询、试渲染与内置模板。 */
@RestController
@RequestMapping("/api/v1/admin/prompts")
public class PromptAdminController {

    private final PromptTemplateApi promptTemplateApi;

    public PromptAdminController(PromptTemplateApi promptTemplateApi) {
        this.promptTemplateApi = promptTemplateApi;
    }

    @GetMapping
    public PageResult<PromptTemplateApi.PromptTemplateView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category) {
        return promptTemplateApi.list(user.workspaceId(), keyword, category, new PageQuery(page, size));
    }

    @GetMapping("/options")
    public List<PromptTemplateApi.PromptTemplateSummary> options(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return promptTemplateApi.options(user.workspaceId());
    }

    @GetMapping("/builtin")
    public List<PromptTemplateApi.PromptBuiltin> builtin(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return promptTemplateApi.builtinTemplates(user.workspaceId());
    }

    @AuditAction(action = "prompt.create", description = "从内置模板安装提示词", targetType = "prompt")
    @PostMapping("/builtin/{key}/install")
    public PromptTemplateApi.PromptTemplateView installBuiltin(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String key) {
        return promptTemplateApi.installBuiltin(user.workspaceId(), user.userId(), key);
    }

    /** 只读 dry-run（ADR-0060）：编辑器实时预览，不写操作审计。 */
    @PostMapping("/preview")
    public PromptTemplateApi.PromptPreviewResult preview(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody PromptTemplateApi.PromptPreviewInput input) {
        return promptTemplateApi.preview(user.workspaceId(), input);
    }

    @GetMapping("/{id}")
    public PromptTemplateApi.PromptTemplateView get(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return promptTemplateApi.get(user.workspaceId(), id);
    }

    @AuditAction(action = "prompt.create", description = "新增提示词模板", targetType = "prompt")
    @PostMapping
    public PromptTemplateApi.PromptTemplateView create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody PromptTemplateApi.PromptTemplateInput input) {
        return promptTemplateApi.create(user.workspaceId(), user.userId(), input);
    }

    @AuditAction(action = "prompt.update", description = "修改提示词模板", targetType = "prompt")
    @PatchMapping("/{id}")
    public PromptTemplateApi.PromptTemplateView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody PromptTemplateApi.PromptTemplateInput input) {
        return promptTemplateApi.update(user.workspaceId(), user.userId(), id, input);
    }

    @AuditAction(action = "prompt.delete", description = "删除提示词模板", targetType = "prompt")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        promptTemplateApi.delete(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/versions")
    public PageResult<PromptTemplateApi.PromptVersionView> versions(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return promptTemplateApi.versions(user.workspaceId(), id, new PageQuery(page, size));
    }

    @GetMapping("/{id}/versions/{versionNo}")
    public PromptTemplateApi.PromptVersionView version(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable int versionNo) {
        return promptTemplateApi.version(user.workspaceId(), id, versionNo);
    }

    @AuditAction(action = "prompt.publish", description = "发布提示词模板版本", targetType = "prompt")
    @PostMapping("/{id}/versions/{versionNo}/publish")
    public PromptTemplateApi.PromptTemplateView publish(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable int versionNo) {
        return promptTemplateApi.publish(user.workspaceId(), id, versionNo);
    }

    @AuditAction(action = "prompt.restore", description = "恢复提示词模板版本为草稿", targetType = "prompt")
    @PostMapping("/{id}/versions/{versionNo}/restore")
    public PromptTemplateApi.PromptTemplateView restore(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable int versionNo) {
        return promptTemplateApi.restore(user.workspaceId(), user.userId(), id, versionNo);
    }

    @GetMapping("/{id}/references")
    public List<PromptTemplateApi.PromptReference> references(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return promptTemplateApi.references(user.workspaceId(), id);
    }
}
