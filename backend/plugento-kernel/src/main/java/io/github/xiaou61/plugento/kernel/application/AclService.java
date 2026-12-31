package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.kernel.api.acl.AclApi;
import io.github.xiaou61.plugento.kernel.api.acl.AclEntryView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.org.OrgApi;
import io.github.xiaou61.plugento.kernel.persistence.AclEntryMapper;
import io.github.xiaou61.plugento.kernel.persistence.AclEntryRow;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** 通用 ACL 引擎（rc.3）：条目存储 + 判定（无条目默认允许、DENY 优先、ADMIN 始终允许；rc.5 增加 ORG 组织单元主体）。 */
@Service
public class AclService implements AclApi {
    private final java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.atomic.AtomicLong> aclVersions =
            new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public long aclVersion(long workspaceId) {
        java.util.concurrent.atomic.AtomicLong counter = aclVersions.get(workspaceId);
        return counter == null ? 0L : counter.get();
    }

    private void bumpAclVersion(long workspaceId) {
        aclVersions.computeIfAbsent(workspaceId, key -> new java.util.concurrent.atomic.AtomicLong())
                .incrementAndGet();
    }


    private static final String ADMIN_ROLE = "ADMIN";

    private final AclEntryMapper mapper;
    private final ObjectProvider<OrgApi> orgApi;

    public AclService(AclEntryMapper mapper, ObjectProvider<OrgApi> orgApi) {
        this.mapper = mapper;
        this.orgApi = orgApi;
    }

    @Override
    public List<AclEntryView> list(long workspaceId, String resourceType, long resourceId) {
        String type = requireResourceType(resourceType);
        return mapper.list(workspaceId, type, resourceId).stream().map(this::toView).toList();
    }

    @Override
    public PageResult<AclEntryView> search(long workspaceId, String resourceType, Long resourceId,
            String subjectType, String subjectId, PageQuery query) {
        PageQuery pageQuery = query == null ? new PageQuery(1, 10) : query;
        String type = resourceType == null || resourceType.isBlank() ? null : requireResourceType(resourceType);
        String subjectKind = subjectType == null || subjectType.isBlank() ? null : normalizeSubjectType(subjectType);
        String subject = subjectId == null || subjectId.isBlank() ? null : subjectId.trim();
        List<AclEntryView> items = mapper
                .search(workspaceId, type, resourceId, subjectKind, subject, pageQuery.size(), pageQuery.offset())
                .stream().map(this::toView).toList();
        long total = mapper.count(workspaceId, type, resourceId, subjectKind, subject);
        return PageResult.of(items, total, pageQuery);
    }

    @Override
    public AclEntryView grant(long workspaceId, long actorId, String resourceType, long resourceId,
            String subjectType, String subjectId, String permission, String effect) {
        String type = requireResourceType(resourceType);
        String subjectKind = normalizeSubjectType(subjectType);
        String subject = subjectId == null ? "" : subjectId.trim();
        if (subject.isEmpty() || subject.length() > 64) {
            throw new IllegalArgumentException("subjectId 不能为空且不超过 64 字符");
        }
        if ("ORG".equals(subjectKind)) {
            requireOrgUnit(workspaceId, subject);
        }
        String perm = normalizePermission(permission);
        String effectValue = normalizeEffect(effect);
        AclEntryRow previous = mapper.find(workspaceId, type, resourceId, subjectKind, subject, perm).orElse(null);
        Instant now = Instant.now();
        AclEntryRow row = new AclEntryRow();
        row.workspaceId = workspaceId;
        row.resourceType = type;
        row.resourceId = resourceId;
        row.subjectType = subjectKind;
        row.subjectId = subject;
        row.permission = perm;
        row.effect = effectValue;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        mapper.upsert(row);
        AclEntryRow saved = mapper.find(workspaceId, type, resourceId, subjectKind, subject, perm).orElse(row);
        bumpAclVersion(workspaceId);
        AuditChanges.record("acl", previous == null ? null : snapshot(previous), snapshot(saved));
        return toView(saved);
    }

    @Override
    public void revoke(long workspaceId, String resourceType, long resourceId, long entryId) {
        String type = requireResourceType(resourceType);
        AclEntryRow existing = mapper.findById(entryId, workspaceId, type, resourceId)
                .orElseThrow(() -> new NotFoundException("ACL 条目不存在"));
        mapper.deleteById(entryId, workspaceId, type, resourceId);
        bumpAclVersion(workspaceId);
        AuditChanges.record("acl", snapshot(existing), null);
    }

    @Override
    public int removeSubject(long workspaceId, String subjectType, String subjectId) {
        String subjectKind = normalizeSubjectType(subjectType);
        int removed = mapper.deleteBySubject(workspaceId, subjectKind, subjectId == null ? "" : subjectId.trim());
        if (removed > 0) {
            bumpAclVersion(workspaceId);
        }
        return removed;
    }

    @Override
    public boolean isAllowed(long workspaceId, String resourceType, long resourceId, Long userId, String userRole,
            String permission) {
        String type = resourceType == null ? "" : resourceType.trim().toLowerCase(Locale.ROOT);
        if (type.isEmpty()) {
            return false;
        }
        String role = userRole;
        if (role == null && userId != null) {
            try {
                role = mapper.findUserRole(workspaceId, userId);
            } catch (RuntimeException ignored) {
                role = null;
            }
        }
        if (role != null && ADMIN_ROLE.equalsIgnoreCase(role)) {
            return true;
        }
        List<AclEntryRow> entries = mapper.list(workspaceId, type, resourceId);
        if (entries.isEmpty()) {
            return true;
        }
        String perm = permission == null ? "" : permission.trim().toUpperCase(Locale.ROOT);
        boolean allowed = false;
        List<Long> orgUnits = null;
        for (AclEntryRow entry : entries) {
            if (!perm.equalsIgnoreCase(entry.permission)) {
                continue;
            }
            boolean matches = ("USER".equals(entry.subjectType) && userId != null
                    && entry.subjectId.equals(String.valueOf(userId)))
                    || ("ROLE".equals(entry.subjectType) && role != null && entry.subjectId.equalsIgnoreCase(role));
            if (!matches && "ORG".equals(entry.subjectType) && userId != null) {
                if (orgUnits == null) {
                    orgUnits = effectiveOrgUnits(workspaceId, userId);
                }
                matches = orgUnits.contains(parseLongOrNull(entry.subjectId));
            }
            if (!matches) {
                continue;
            }
            if ("DENY".equals(entry.effect)) {
                return false;
            }
            if ("ALLOW".equals(entry.effect)) {
                allowed = true;
            }
        }
        return allowed;
    }

    private void requireOrgUnit(long workspaceId, String subjectId) {
        Long unitId = parseLongOrNull(subjectId);
        OrgApi org = orgApi.getIfAvailable();
        boolean exists = org != null && unitId != null && unitId > 0
                && org.listUnits(workspaceId).stream().anyMatch(unit -> unit.id() == unitId);
        if (!exists) {
            throw new IllegalArgumentException("组织单元不存在：" + subjectId);
        }
    }

    private List<Long> effectiveOrgUnits(long workspaceId, long userId) {
        OrgApi org = orgApi.getIfAvailable();
        if (org == null) {
            return List.of();
        }
        try {
            List<Long> units = org.listEffectiveUnitIds(workspaceId, userId);
            return units == null ? List.of() : units;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static Long parseLongOrNull(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String requireResourceType(String resourceType) {
        String type = resourceType == null ? "" : resourceType.trim().toLowerCase(Locale.ROOT);
        if (type.isEmpty() || type.length() > 32 || !type.matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("资源类型不合法（小写字母、数字、下划线或连字符，≤32 字符）");
        }
        return type;
    }

    private static String normalizeSubjectType(String subjectType) {
        String value = subjectType == null ? "" : subjectType.trim().toUpperCase(Locale.ROOT);
        if (!"USER".equals(value) && !"ROLE".equals(value) && !"ORG".equals(value)) {
            throw new IllegalArgumentException("主体类型只能是 USER、ROLE 或 ORG");
        }
        return value;
    }

    private static String normalizePermission(String permission) {
        String value = permission == null ? "" : permission.trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty() || value.length() > 32) {
            throw new IllegalArgumentException("权限不能为空且不超过 32 字符");
        }
        return value;
    }

    private static String normalizeEffect(String effect) {
        String value = effect == null ? "ALLOW" : effect.trim().toUpperCase(Locale.ROOT);
        if (!"ALLOW".equals(value) && !"DENY".equals(value)) {
            throw new IllegalArgumentException("效果只能是 ALLOW 或 DENY");
        }
        return value;
    }

    private static Map<String, Object> snapshot(AclEntryRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("resourceType", row.resourceType);
        out.put("resourceId", row.resourceId);
        out.put("subjectType", row.subjectType);
        out.put("subjectId", row.subjectId);
        out.put("permission", row.permission);
        out.put("effect", row.effect);
        return out;
    }

    private AclEntryView toView(AclEntryRow row) {
        return new AclEntryView(row.id, row.resourceType, row.resourceId, row.subjectType, row.subjectId,
                row.permission, row.effect, row.createdAt);
    }
}
