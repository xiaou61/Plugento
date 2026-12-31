package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.knowledge.MemoryApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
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
import org.springframework.web.bind.annotation.RestController;

/** 长期记忆接口：当前用户可见的工作区共享记忆与个人记忆（模块未启用时 404）。 */
@RestController
@RequestMapping("/api/v1")
public class MemoryController {

    public record MemoryInput(String title, String content, Boolean shared, Long agentProfileId) {}

    public record MemoryUpdateInput(String title, String content) {}

    private final ObjectProvider<MemoryApi> memoryApi;
    private final PlatformSettingsApi settingsApi;
    private final ChatApi chatApi;

    public MemoryController(ObjectProvider<MemoryApi> memoryApi, PlatformSettingsApi settingsApi,
            ChatApi chatApi) {
        this.memoryApi = memoryApi;
        this.settingsApi = settingsApi;
        this.chatApi = chatApi;
    }

    @GetMapping("/memory")
    public List<MemoryApi.MemoryView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).list(user.workspaceId(), user.userId());
    }

    @AuditAction(action = "memory.create", description = "新增长期记忆", targetType = "memory")
    @PostMapping("/memory")
    public MemoryApi.MemoryView create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody MemoryInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).create(user.workspaceId(), user.userId(), input.title(), input.content(),
                input.shared() != null && input.shared(), input.agentProfileId(), "ADMIN".equals(user.role()),
                "USER", null);
    }

    @AuditAction(action = "memory.update", description = "修改长期记忆", targetType = "memory")
    @PutMapping("/memory/{id}")
    public MemoryApi.MemoryView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody MemoryUpdateInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).update(user.workspaceId(), user.userId(), "ADMIN".equals(user.role()),
                id, input.title(), input.content(), "UPDATE");
    }

    @AuditAction(action = "memory.delete", description = "删除长期记忆", targetType = "memory")
    @DeleteMapping("/memory/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        api(user.workspaceId()).delete(user.workspaceId(), user.userId(), "ADMIN".equals(user.role()), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/sessions/{sessionId}/summary")
    public MemoryApi.SessionSummaryView sessionSummary(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        return api(user.workspaceId()).getSessionSummary(user.workspaceId(), user.userId(), sessionId);
    }

    @AuditAction(action = "memory.summary.refresh", description = "刷新会话纪要", targetType = "session")
    @PostMapping("/sessions/{sessionId}/summary/refresh")
    public MemoryApi.SessionSummaryView refreshSessionSummary(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        chatApi.requireSessionAccess(user.workspaceId(), user.userId(), sessionId, SessionRole.PARTICIPANT);
        return api(user.workspaceId()).refreshSessionSummary(user.workspaceId(), user.userId(), sessionId);
    }

    private MemoryApi api(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "knowledge")) {
            throw new NotFoundException("记忆模块未启用");
        }
        MemoryApi api = memoryApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("记忆模块未启用");
        }
        return api;
    }
}
