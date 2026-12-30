package io.github.xiaou61.plugento.org.application;

import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Digests;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.acl.AclApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.identity.ExternalIdentityResolver;
import io.github.xiaou61.plugento.kernel.api.org.OrgApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.org.persistence.OrgPolicyTemplateMapper;
import io.github.xiaou61.plugento.org.persistence.OrgPolicyTemplateRow;
import io.github.xiaou61.plugento.org.persistence.OrgScimTokenMapper;
import io.github.xiaou61.plugento.org.persistence.OrgScimTokenRow;
import io.github.xiaou61.plugento.org.persistence.OrgUnitMapper;
import io.github.xiaou61.plugento.org.persistence.OrgUnitRow;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 组织治理服务：组织单元树 + SCIM 2.0 入站同步（Users/Groups）+ 组织级策略模板。 */
@Service
public class OrgService implements OrgApi {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern SCIM_FILTER = Pattern.compile("(?i)^\\s*(\\w+)\\s+eq\\s+\"?([^\"]+)\"?\\s*$");

    private final OrgUnitMapper unitMapper;
    private final OrgScimTokenMapper tokenMapper;
    private final OrgPolicyTemplateMapper templateMapper;
    private final AccountApi accountApi;
    private final ExternalIdentityResolver identityResolver;
    private final PlatformSettingsApi settingsApi;
    private final AclApi aclApi;

    public OrgService(OrgUnitMapper unitMapper, OrgScimTokenMapper tokenMapper,
            OrgPolicyTemplateMapper templateMapper, AccountApi accountApi,
            ExternalIdentityResolver identityResolver, PlatformSettingsApi settingsApi, AclApi aclApi) {
        this.unitMapper = unitMapper;
        this.tokenMapper = tokenMapper;
        this.templateMapper = templateMapper;
        this.accountApi = accountApi;
        this.identityResolver = identityResolver;
        this.settingsApi = settingsApi;
        this.aclApi = aclApi;
    }

    // ---------- 组织单元 ----------

    @Override
    public List<OrgUnitView> listUnits(long workspaceId) {
        return unitMapper.list(workspaceId).stream().map(this::toUnitView).toList();
    }

    @Override
    @Transactional
    public OrgUnitView createUnit(long workspaceId, long actorId, OrgUnitInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        OrgUnitRow row = new OrgUnitRow();
        row.workspaceId = workspaceId;
        row.externalId = trimToNull(input.externalId());
        row.name = requireText(input.name(), "name", 120);
        row.parentId = input.parentId();
        validateParent(workspaceId, row.parentId, null);
        if (row.externalId != null && unitMapper.findByExternalId(workspaceId, row.externalId).isPresent()) {
            throw new IllegalArgumentException("组织单元外部 ID 已存在：" + row.externalId);
        }
        Instant now = Instant.now();
        row.createdAt = now;
        row.updatedAt = now;
        unitMapper.insert(row);
        AuditChanges.record(null, unitRowSnapshot(row));
        return toUnitView(row);
    }

    @Override
    @Transactional
    public OrgUnitView updateUnit(long workspaceId, long id, OrgUnitInput input) {
        OrgUnitRow row = requireUnit(workspaceId, id);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        OrgUnitView before = toUnitView(row);
        row.externalId = input.externalId() == null ? row.externalId : trimToNull(input.externalId());
        row.name = requireText(input.name(), "name", 120);
        row.parentId = input.parentId();
        validateParent(workspaceId, row.parentId, id);
        row.updatedAt = Instant.now();
        unitMapper.update(row);
        AuditChanges.record(unitSnapshot(before), unitSnapshot(toUnitView(row)));
        return toUnitView(row);
    }

    @Override
    @Transactional
    public void deleteUnit(long workspaceId, long id) {
        OrgUnitRow row = requireUnit(workspaceId, id);
        for (OrgUnitRow other : unitMapper.list(workspaceId)) {
            if (other.parentId != null && other.parentId == id) {
                throw new IllegalArgumentException("该组织单元下仍有子单元，请先删除或移动子单元");
            }
        }
        unitMapper.deleteMembers(id);
        unitMapper.delete(id, workspaceId);
        aclApi.removeSubject(workspaceId, "ORG", String.valueOf(id));
        AuditChanges.record(unitRowSnapshot(row), null);
    }

    @Override
    public void addUnitMember(long workspaceId, long unitId, long userId) {
        requireUnit(workspaceId, unitId);
        accountApi.getMemberDetail(workspaceId, userId);
        unitMapper.insertMember(workspaceId, unitId, userId, Instant.now());
    }

    @Override
    public void removeUnitMember(long workspaceId, long unitId, long userId) {
        requireUnit(workspaceId, unitId);
        unitMapper.deleteMember(unitId, userId);
    }

    @Override
    public List<Long> listUnitMemberIds(long workspaceId, long unitId) {
        requireUnit(workspaceId, unitId);
        return unitMapper.listMemberIds(unitId);
    }

    @Override
    public List<Long> listEffectiveUnitIds(long workspaceId, long userId) {
        if (userId <= 0) {
            return List.of();
        }
        List<Long> direct = unitMapper.listUnitIdsByUser(workspaceId, userId);
        if (direct.isEmpty()) {
            return List.of();
        }
        Map<Long, Long> parentById = new HashMap<>();
        for (OrgUnitRow unit : unitMapper.list(workspaceId)) {
            parentById.put(unit.id, unit.parentId);
        }
        LinkedHashSet<Long> out = new LinkedHashSet<>();
        for (Long id : direct) {
            Long cursor = id;
            int guard = 0;
            while (cursor != null && guard++ < 100 && out.add(cursor)) {
                cursor = parentById.get(cursor);
            }
        }
        return List.copyOf(out);
    }

    private void validateParent(long workspaceId, Long parentId, Long selfId) {
        if (parentId == null) {
            return;
        }
        if (selfId != null && parentId.equals(selfId)) {
            throw new IllegalArgumentException("组织单元不能以自身为上级");
        }
        OrgUnitRow parent = unitMapper.find(parentId, workspaceId)
                .orElseThrow(() -> new IllegalArgumentException("上级组织单元不存在：" + parentId));
        Long cursor = parent.parentId;
        int guard = 0;
        while (cursor != null && guard++ < 100) {
            if (selfId != null && cursor.equals(selfId)) {
                throw new IllegalArgumentException("组织单元层级不能形成环");
            }
            OrgUnitRow next = unitMapper.find(cursor, workspaceId).orElse(null);
            cursor = next == null ? null : next.parentId;
        }
    }

    private OrgUnitRow requireUnit(long workspaceId, long id) {
        return unitMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("组织单元不存在：" + id));
    }

    private OrgUnitView toUnitView(OrgUnitRow row) {
        return new OrgUnitView(row.id, row.externalId, row.name, row.parentId,
                unitMapper.memberCount(row.id), row.createdAt, row.updatedAt);
    }

    private static Map<String, Object> unitSnapshot(OrgUnitView view) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("externalId", view.externalId());
        snap.put("name", view.name());
        snap.put("parentId", view.parentId());
        return snap;
    }

    private static Map<String, Object> unitRowSnapshot(OrgUnitRow row) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("externalId", row.externalId);
        snap.put("name", row.name);
        snap.put("parentId", row.parentId);
        return snap;
    }

    // ---------- SCIM 令牌 ----------

    @Override
    public List<ScimTokenView> listScimTokens(long workspaceId) {
        return tokenMapper.list(workspaceId).stream().map(this::toTokenView).toList();
    }

    @Override
    @Transactional
    public ScimTokenCreated createScimToken(long workspaceId, long actorId, String name) {
        String cleanName = requireText(name, "name", 100);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = "scim_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        OrgScimTokenRow row = new OrgScimTokenRow();
        row.workspaceId = workspaceId;
        row.name = cleanName;
        row.tokenHash = Digests.sha256Hex(raw);
        row.tokenPrefix = raw.substring(0, Math.min(14, raw.length()));
        row.enabled = true;
        row.createdBy = actorId;
        row.createdAt = Instant.now();
        tokenMapper.insert(row);
        AuditChanges.record(null, Map.of("name", cleanName, "tokenPrefix", row.tokenPrefix));
        return new ScimTokenCreated(toTokenView(row), raw);
    }

    @Override
    public void deleteScimToken(long workspaceId, long id) {
        if (tokenMapper.delete(id, workspaceId) == 0) {
            throw new NotFoundException("SCIM 令牌不存在：" + id);
        }
    }

    private ScimTokenView toTokenView(OrgScimTokenRow row) {
        return new ScimTokenView(row.id, row.name, row.tokenPrefix, row.enabled == null || row.enabled,
                row.lastUsedAt, row.createdAt);
    }

    // ---------- 策略模板 ----------

    @Override
    public List<PolicyTemplateView> listPolicyTemplates(long workspaceId) {
        return templateMapper.list(workspaceId).stream().map(this::toTemplateView).toList();
    }

    @Override
    @Transactional
    public PolicyTemplateView createPolicyTemplate(long workspaceId, long actorId, PolicyTemplateInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String settingsJson = normalizeSettingsJson(input.settingsJson());
        OrgPolicyTemplateRow row = new OrgPolicyTemplateRow();
        row.workspaceId = workspaceId;
        row.name = requireText(input.name(), "name", 120);
        row.description = trimToNull(input.description());
        row.settingsJson = settingsJson;
        row.createdBy = actorId;
        Instant now = Instant.now();
        row.createdAt = now;
        row.updatedAt = now;
        templateMapper.insert(row);
        AuditChanges.record(null, templateRowSnapshot(row));
        return toTemplateView(row);
    }

    @Override
    @Transactional
    public PolicyTemplateView updatePolicyTemplate(long workspaceId, long id, PolicyTemplateInput input) {
        OrgPolicyTemplateRow row = requireTemplate(workspaceId, id);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        PolicyTemplateView before = toTemplateView(row);
        row.name = requireText(input.name(), "name", 120);
        row.description = trimToNull(input.description());
        row.settingsJson = normalizeSettingsJson(input.settingsJson());
        row.updatedAt = Instant.now();
        templateMapper.update(row);
        AuditChanges.record(templateSnapshot(before), templateSnapshot(toTemplateView(row)));
        return toTemplateView(row);
    }

    @Override
    public void deletePolicyTemplate(long workspaceId, long id) {
        OrgPolicyTemplateRow row = requireTemplate(workspaceId, id);
        templateMapper.delete(id, workspaceId);
        AuditChanges.record(templateRowSnapshot(row), null);
    }

    @Override
    public int applyPolicyTemplate(long workspaceId, long actorId, long id) {
        OrgPolicyTemplateRow row = requireTemplate(workspaceId, id);
        Map<String, Object> values = parseSettings(row.settingsJson);
        settingsApi.updateSettings(workspaceId, values);
        AuditChanges.record("org-policy", null, Map.of("templateId", row.id, "name", row.name, "keys", values.keySet()));
        return values.size();
    }

    private OrgPolicyTemplateRow requireTemplate(long workspaceId, long id) {
        return templateMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("策略模板不存在：" + id));
    }

    private static String normalizeSettingsJson(String settingsJson) {
        parseSettings(settingsJson);
        return settingsJson.trim();
    }

    private static Map<String, Object> parseSettings(String settingsJson) {
        try {
            JsonNode root = Json.mapper().readTree(settingsJson == null || settingsJson.isBlank() ? "{}" : settingsJson);
            if (root == null || !root.isObject() || root.isEmpty()) {
                throw new IllegalArgumentException("settingsJson 须为非空 JSON 对象");
            }
            Map<String, Object> values = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : root.properties()) {
                JsonNode value = entry.getValue();
                if (value == null) {
                    continue;
                }
                if (value.isBoolean()) {
                    values.put(entry.getKey(), value.asBoolean());
                } else if (value.isIntegralNumber()) {
                    values.put(entry.getKey(), value.asInt());
                } else if (value.isString()) {
                    // 数字型设置允许以字符串传入（与平台设置接口保持一致）
                    values.put(entry.getKey(), value.asText());
                } else {
                    throw new IllegalArgumentException("设置项 " + entry.getKey() + " 类型不受支持");
                }
            }
            if (values.isEmpty()) {
                throw new IllegalArgumentException("settingsJson 须为非空 JSON 对象");
            }
            return values;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("settingsJson 不是合法 JSON 对象");
        }
    }

    private PolicyTemplateView toTemplateView(OrgPolicyTemplateRow row) {
        return new PolicyTemplateView(row.id, row.name, row.description, row.settingsJson,
                row.createdAt, row.updatedAt);
    }

    private static Map<String, Object> templateSnapshot(PolicyTemplateView view) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("name", view.name());
        snap.put("description", view.description());
        snap.put("settingsJson", view.settingsJson());
        return snap;
    }

    private static Map<String, Object> templateRowSnapshot(OrgPolicyTemplateRow row) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("name", row.name);
        snap.put("description", row.description);
        snap.put("settingsJson", row.settingsJson);
        return snap;
    }

    // ---------- SCIM 2.0 ----------

    @Override
    public long authenticateScimToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new IllegalArgumentException("SCIM 令牌无效");
        }
        OrgScimTokenRow row = tokenMapper.findByHash(Digests.sha256Hex(rawToken.trim()))
                .orElseThrow(() -> new IllegalArgumentException("SCIM 令牌无效"));
        if (row.enabled == null || !row.enabled) {
            throw new IllegalArgumentException("SCIM 令牌已停用");
        }
        tokenMapper.touch(row.id, Instant.now());
        return row.workspaceId;
    }

    @Override
    public ScimUserList scimListUsers(long workspaceId, String filter, int startIndex, int count) {
        int start = Math.max(1, startIndex);
        int size = count <= 0 ? 100 : Math.min(count, 200);
        Map<String, String> parsed = parseFilter(filter);
        List<ScimUser> all = new ArrayList<>();
        for (AccountApi.MemberDetail member : accountApi.listMemberDetails(workspaceId)) {
            if (parsed != null && !matchesUserFilter(member, parsed)) {
                continue;
            }
            all.add(toScimUser(member));
        }
        int total = all.size();
        int from = Math.min(total, start - 1);
        int to = Math.min(total, from + size);
        return new ScimUserList(start, total, List.copyOf(all.subList(from, to)));
    }

    @Override
    public ScimUser scimGetUser(long workspaceId, long userId) {
        return toScimUser(accountApi.getMemberDetail(workspaceId, userId));
    }

    @Override
    @Transactional
    public ScimUser scimCreateUser(long workspaceId, ScimUserInput input) {
        if (input == null || input.userName() == null || input.userName().isBlank()) {
            throw new IllegalArgumentException("userName 不能为空");
        }
        String userName = input.userName().trim();
        String displayName = input.displayName() == null || input.displayName().isBlank()
                ? userName : input.displayName().trim();
        ExternalIdentityResolver.ResolvedUser resolved = identityResolver.resolve(workspaceId, "scim",
                "scim:" + workspaceId, userName, null, displayName, userName, true);
        boolean active = input.active() == null || input.active();
        AccountApi.MemberDetail detail = accountApi.updateMemberDetail(workspaceId, resolved.userId(),
                displayName, active);
        return toScimUser(detail);
    }

    @Override
    @Transactional
    public ScimUser scimUpdateUser(long workspaceId, long userId, ScimUserInput input) {
        AccountApi.MemberDetail current = accountApi.getMemberDetail(workspaceId, userId);
        String displayName = input == null || input.displayName() == null || input.displayName().isBlank()
                ? current.displayName() : input.displayName().trim();
        boolean active = input == null || input.active() == null
                ? "ACTIVE".equalsIgnoreCase(current.status()) : input.active();
        return toScimUser(accountApi.updateMemberDetail(workspaceId, userId, displayName, active));
    }

    @Override
    @Transactional
    public void scimDeleteUser(long workspaceId, long userId) {
        AccountApi.MemberDetail current = accountApi.getMemberDetail(workspaceId, userId);
        accountApi.updateMemberDetail(workspaceId, userId, current.displayName(), false);
    }

    @Override
    public ScimGroupList scimListGroups(long workspaceId, String filter, int startIndex, int count) {
        int start = Math.max(1, startIndex);
        int size = count <= 0 ? 100 : Math.min(count, 200);
        Map<String, String> parsed = parseFilter(filter);
        List<ScimGroup> all = new ArrayList<>();
        for (OrgUnitRow unit : unitMapper.list(workspaceId)) {
            if (parsed != null) {
                String field = parsed.get("field");
                String value = parsed.get("value");
                if ("displayname".equals(field) && !unit.name.equals(value)) {
                    continue;
                }
                if ("externalid".equals(field) && !String.valueOf(unit.externalId).equals(value)) {
                    continue;
                }
            }
            all.add(toScimGroup(unit));
        }
        int total = all.size();
        int from = Math.min(total, start - 1);
        int to = Math.min(total, from + size);
        return new ScimGroupList(start, total, List.copyOf(all.subList(from, to)));
    }

    @Override
    public ScimGroup scimGetGroup(long workspaceId, long groupId) {
        return toScimGroup(requireUnit(workspaceId, groupId));
    }

    @Override
    @Transactional
    public ScimGroup scimCreateGroup(long workspaceId, ScimGroupInput input) {
        if (input == null || input.displayName() == null || input.displayName().isBlank()) {
            throw new IllegalArgumentException("displayName 不能为空");
        }
        OrgUnitView created = createUnit(workspaceId, 0, new OrgUnitInput(input.externalId(),
                input.displayName(), null));
        replaceGroupMembers(workspaceId, created.id(), input.memberIds());
        return toScimGroup(requireUnit(workspaceId, created.id()));
    }

    @Override
    @Transactional
    public ScimGroup scimUpdateGroup(long workspaceId, long groupId, ScimGroupInput input) {
        OrgUnitRow row = requireUnit(workspaceId, groupId);
        if (input != null) {
            if (input.displayName() != null && !input.displayName().isBlank()) {
                row.name = requireText(input.displayName(), "displayName", 120);
            }
            if (input.externalId() != null) {
                row.externalId = trimToNull(input.externalId());
            }
            row.updatedAt = Instant.now();
            unitMapper.update(row);
            if (input.memberIds() != null) {
                replaceGroupMembers(workspaceId, groupId, input.memberIds());
            }
        }
        return toScimGroup(requireUnit(workspaceId, groupId));
    }

    @Override
    @Transactional
    public void scimDeleteGroup(long workspaceId, long groupId) {
        requireUnit(workspaceId, groupId);
        unitMapper.deleteMembers(groupId);
        unitMapper.delete(groupId, workspaceId);
    }

    private void replaceGroupMembers(long workspaceId, long groupId, List<Long> memberIds) {
        unitMapper.deleteMembers(groupId);
        if (memberIds == null) {
            return;
        }
        Instant now = Instant.now();
        for (Long userId : memberIds) {
            if (userId == null) {
                continue;
            }
            try {
                accountApi.getMemberDetail(workspaceId, userId);
                unitMapper.insertMember(workspaceId, groupId, userId, now);
            } catch (RuntimeException ignored) {
                // 成员不存在时忽略该成员，避免整组同步失败
            }
        }
    }

    private ScimGroup toScimGroup(OrgUnitRow row) {
        return new ScimGroup(row.id, row.externalId, row.name, unitMapper.listMemberIds(row.id));
    }

    private static ScimUser toScimUser(AccountApi.MemberDetail detail) {
        return new ScimUser(detail.userId(), detail.username(), detail.displayName(),
                "ACTIVE".equalsIgnoreCase(detail.status()));
    }

    private static boolean matchesUserFilter(AccountApi.MemberDetail member, Map<String, String> filter) {
        String field = filter.get("field");
        String value = filter.get("value");
        return switch (field) {
            case "username" -> member.username().equalsIgnoreCase(value);
            case "displayname" -> member.displayName().equalsIgnoreCase(value);
            default -> true;
        };
    }

    private static Map<String, String> parseFilter(String filter) {
        if (filter == null || filter.isBlank()) {
            return null;
        }
        Matcher matcher = SCIM_FILTER.matcher(filter);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("不支持的 SCIM filter（仅支持 field eq \"value\"）");
        }
        return Map.of("field", matcher.group(1).toLowerCase(Locale.ROOT), "value", matcher.group(2));
    }

    private static String requireText(String value, String field, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty() || text.length() > maxLength) {
            throw new IllegalArgumentException(field + " 不能为空且不超过 " + maxLength + " 字符");
        }
        return text;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }
}
