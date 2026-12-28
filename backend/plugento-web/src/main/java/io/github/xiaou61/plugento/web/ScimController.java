package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.org.OrgApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** SCIM 2.0 入站目录同步（Users / Groups）：Bearer SCIM 令牌鉴权，绕过浏览器会话。 */
@RestController
@RequestMapping("/api/v1/scim/v2")
public class ScimController {

    private static final String USER_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:User";
    private static final String GROUP_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:Group";
    private static final String LIST_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:ListResponse";

    private final ObjectProvider<OrgApi> orgApi;
    private final PlatformSettingsApi settingsApi;

    public ScimController(ObjectProvider<OrgApi> orgApi, PlatformSettingsApi settingsApi) {
        this.orgApi = orgApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/Users")
    public Map<String, Object> listUsers(HttpServletRequest request,
            @RequestParam(required = false) String filter,
            @RequestParam(defaultValue = "1") int startIndex,
            @RequestParam(defaultValue = "100") int count) {
        long workspaceId = workspace(request);
        OrgApi.ScimUserList list = api().scimListUsers(workspaceId, filter, startIndex, count);
        List<Map<String, Object>> resources = list.resources().stream().map(ScimController::userJson).toList();
        return listResponse(list.totalResults(), list.startIndex(), resources);
    }

    @GetMapping("/Users/{id}")
    public Map<String, Object> getUser(HttpServletRequest request, @PathVariable long id) {
        long workspaceId = workspace(request);
        try {
            return userJson(api().scimGetUser(workspaceId, id));
        } catch (NotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @AuditAction(action = "scim.user.create", description = "SCIM 创建用户", targetType = "scim-user")
    @PostMapping("/Users")
    public ResponseEntity<Map<String, Object>> createUser(HttpServletRequest request,
            @RequestBody Map<String, Object> body) {
        long workspaceId = workspace(request);
        OrgApi.ScimUser created = api().scimCreateUser(workspaceId, userInput(body));
        return ResponseEntity.status(HttpStatus.CREATED).body(userJson(created));
    }

    @AuditAction(action = "scim.user.update", description = "SCIM 更新用户", targetType = "scim-user")
    @PutMapping("/Users/{id}")
    public Map<String, Object> updateUser(HttpServletRequest request, @PathVariable long id,
            @RequestBody Map<String, Object> body) {
        long workspaceId = workspace(request);
        try {
            return userJson(api().scimUpdateUser(workspaceId, id, userInput(body)));
        } catch (NotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @AuditAction(action = "scim.user.delete", description = "SCIM 停用用户", targetType = "scim-user")
    @DeleteMapping("/Users/{id}")
    public ResponseEntity<Void> deleteUser(HttpServletRequest request, @PathVariable long id) {
        long workspaceId = workspace(request);
        try {
            api().scimDeleteUser(workspaceId, id);
        } catch (NotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/Groups")
    public Map<String, Object> listGroups(HttpServletRequest request,
            @RequestParam(required = false) String filter,
            @RequestParam(defaultValue = "1") int startIndex,
            @RequestParam(defaultValue = "100") int count) {
        long workspaceId = workspace(request);
        OrgApi.ScimGroupList list = api().scimListGroups(workspaceId, filter, startIndex, count);
        List<Map<String, Object>> resources = list.resources().stream().map(ScimController::groupJson).toList();
        return listResponse(list.totalResults(), list.startIndex(), resources);
    }

    @GetMapping("/Groups/{id}")
    public Map<String, Object> getGroup(HttpServletRequest request, @PathVariable long id) {
        long workspaceId = workspace(request);
        try {
            return groupJson(api().scimGetGroup(workspaceId, id));
        } catch (NotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @AuditAction(action = "scim.group.create", description = "SCIM 创建组织组", targetType = "org-unit")
    @PostMapping("/Groups")
    public ResponseEntity<Map<String, Object>> createGroup(HttpServletRequest request,
            @RequestBody Map<String, Object> body) {
        long workspaceId = workspace(request);
        OrgApi.ScimGroup created = api().scimCreateGroup(workspaceId, groupInput(body));
        return ResponseEntity.status(HttpStatus.CREATED).body(groupJson(created));
    }

    @AuditAction(action = "scim.group.update", description = "SCIM 更新组织组成员", targetType = "org-unit")
    @PutMapping("/Groups/{id}")
    public Map<String, Object> updateGroup(HttpServletRequest request, @PathVariable long id,
            @RequestBody Map<String, Object> body) {
        long workspaceId = workspace(request);
        try {
            return groupJson(api().scimUpdateGroup(workspaceId, id, groupInput(body)));
        } catch (NotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @AuditAction(action = "scim.group.delete", description = "SCIM 删除组织组", targetType = "org-unit")
    @DeleteMapping("/Groups/{id}")
    public ResponseEntity<Void> deleteGroup(HttpServletRequest request, @PathVariable long id) {
        long workspaceId = workspace(request);
        try {
            api().scimDeleteGroup(workspaceId, id);
        } catch (NotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
        return ResponseEntity.noContent().build();
    }

    private long workspace(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "缺少 SCIM Bearer 令牌");
        }
        try {
            long workspaceId = api().authenticateScimToken(header.substring(7).trim());
            if (!settingsApi.isFeatureEnabled(workspaceId, "org")) {
                throw new NotFoundException("组织治理模块未启用");
            }
            return workspaceId;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "SCIM 令牌无效");
        }
    }

    private OrgApi api() {
        OrgApi api = orgApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("组织治理模块未启用");
        }
        return api;
    }

    private static OrgApi.ScimUserInput userInput(Map<String, Object> body) {
        if (body == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String userName = text(body.get("userName"));
        String displayName = text(body.get("displayName"));
        if (displayName.isBlank() && body.get("name") instanceof Map<?, ?> name) {
            displayName = text(name.get("formatted"));
            if (displayName.isBlank()) {
                String given = text(name.get("givenName"));
                String family = text(name.get("familyName"));
                displayName = (given + " " + family).trim();
            }
        }
        Boolean active = body.get("active") instanceof Boolean value ? value : null;
        return new OrgApi.ScimUserInput(userName, displayName, active);
    }

    private static OrgApi.ScimGroupInput groupInput(Map<String, Object> body) {
        if (body == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        List<Long> memberIds = null;
        if (body.get("members") instanceof List<?> members) {
            memberIds = new ArrayList<>();
            for (Object item : members) {
                if (item instanceof Map<?, ?> map) {
                    String value = text(map.get("value"));
                    if (!value.isBlank()) {
                        try {
                            memberIds.add(Long.parseLong(value));
                        } catch (NumberFormatException ignored) {
                            // 忽略非本地用户 ID 的成员
                        }
                    }
                }
            }
        }
        return new OrgApi.ScimGroupInput(text(body.get("externalId")), text(body.get("displayName")), memberIds);
    }

    private static Map<String, Object> listResponse(int total, int startIndex, List<Map<String, Object>> resources) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemas", List.of(LIST_SCHEMA));
        out.put("totalResults", total);
        out.put("startIndex", startIndex);
        out.put("itemsPerPage", resources.size());
        out.put("Resources", resources);
        return out;
    }

    private static Map<String, Object> userJson(OrgApi.ScimUser user) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemas", List.of(USER_SCHEMA));
        out.put("id", String.valueOf(user.id()));
        out.put("userName", user.userName());
        out.put("displayName", user.displayName());
        out.put("active", user.active());
        return out;
    }

    private static Map<String, Object> groupJson(OrgApi.ScimGroup group) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemas", List.of(GROUP_SCHEMA));
        out.put("id", String.valueOf(group.id()));
        if (group.externalId() != null) {
            out.put("externalId", group.externalId());
        }
        out.put("displayName", group.displayName());
        List<Map<String, Object>> members = new ArrayList<>();
        if (group.memberIds() != null) {
            for (Long id : group.memberIds()) {
                members.add(Map.of("value", String.valueOf(id)));
            }
        }
        out.put("members", members);
        return out;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
