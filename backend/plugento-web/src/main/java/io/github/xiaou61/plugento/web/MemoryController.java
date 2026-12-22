package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.knowledge.MemoryApi;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 长期记忆接口：当前用户可见的工作区共享记忆与个人记忆（模块未启用时 404）。 */
@RestController
@RequestMapping("/api/v1")
public class MemoryController {

    public record MemoryInput(String title, String content, Boolean shared, Long agentProfileId) {}

    private final ObjectProvider<MemoryApi> memoryApi;

    public MemoryController(ObjectProvider<MemoryApi> memoryApi) {
        this.memoryApi = memoryApi;
    }

    @GetMapping("/memory")
    public List<MemoryApi.MemoryView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api().list(user.workspaceId(), user.userId());
    }

    @AuditAction(action = "memory.create", description = "新增长期记忆", targetType = "memory")
    @PostMapping("/memory")
    public MemoryApi.MemoryView create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody MemoryInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api().create(user.workspaceId(), user.userId(), input.title(), input.content(),
                input.shared() != null && input.shared(), input.agentProfileId(), "ADMIN".equals(user.role()));
    }

    @AuditAction(action = "memory.delete", description = "删除长期记忆", targetType = "memory")
    @DeleteMapping("/memory/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        api().delete(user.workspaceId(), user.userId(), "ADMIN".equals(user.role()), id);
        return ResponseEntity.noContent().build();
    }

    private MemoryApi api() {
        MemoryApi api = memoryApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("记忆模块未启用");
        }
        return api;
    }
}
