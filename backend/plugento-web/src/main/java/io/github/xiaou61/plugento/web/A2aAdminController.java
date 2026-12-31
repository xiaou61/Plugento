package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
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

/** 管理端 A2A 互操作接口（仅 ADMIN；features.a2a 关闭时统一返回 404）。 */
@RestController
@RequestMapping("/api/v1/admin/a2a")
public class A2aAdminController {

    private final ObjectProvider<A2aApi> a2aApi;
    private final PlatformSettingsApi settingsApi;

    public A2aAdminController(ObjectProvider<A2aApi> a2aApi, PlatformSettingsApi settingsApi) {
        this.a2aApi = a2aApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/agent-cards")
    public List<A2aApi.ExposedTargetView> exposedTargets(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).listExposedTargets(user.workspaceId());
    }

    @GetMapping("/tasks")
    public PageResult<A2aApi.TaskSummaryView> tasks(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listAllTasks(user.workspaceId(), PageQuery.of(page, size));
    }

    @GetMapping("/remote-agents")
    public PageResult<A2aApi.RemoteAgentView> listRemoteAgents(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listRemoteAgents(user.workspaceId(), PageQuery.of(page, size));
    }

    @AuditAction(action = "a2a.remote.create", description = "登记远程 A2A Agent", targetType = "a2a_remote_agent")
    @PostMapping("/remote-agents")
    public A2aApi.RemoteAgentView createRemoteAgent(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody A2aApi.RemoteAgentInput input,
            HttpServletRequest http) {
        A2aApi.RemoteAgentView view = api(user.workspaceId()).createRemoteAgent(user.workspaceId(), user.userId(),
                input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "a2a.remote.update", description = "修改远程 A2A Agent", targetType = "a2a_remote_agent")
    @PatchMapping("/remote-agents/{id}")
    public A2aApi.RemoteAgentView updateRemoteAgent(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody A2aApi.RemoteAgentInput input,
            HttpServletRequest http) {
        A2aApi.RemoteAgentView view = api(user.workspaceId()).updateRemoteAgent(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @AuditAction(action = "a2a.remote.delete", description = "删除远程 A2A Agent", targetType = "a2a_remote_agent")
    @DeleteMapping("/remote-agents/{id}")
    public ResponseEntity<Void> deleteRemoteAgent(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        api(user.workspaceId()).deleteRemoteAgent(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "a2a.remote.refresh", description = "刷新远程 A2A Agent Card", targetType = "a2a_remote_agent")
    @PostMapping("/remote-agents/{id}/refresh")
    public A2aApi.RemoteAgentView refreshRemoteAgent(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        A2aApi.RemoteAgentView view = api(user.workspaceId()).refreshRemoteAgent(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    private A2aApi api(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "a2a")) {
            throw new NotFoundException("A2A 模块未启用");
        }
        A2aApi api = a2aApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("A2A 模块未启用");
        }
        return api;
    }
}
