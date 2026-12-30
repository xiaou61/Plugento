package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.account.api.UnauthenticatedException;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.web.persistence.AppApiKeyMapper;
import io.github.xiaou61.plugento.web.persistence.AppApiKeyRow;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 应用级 API Key（ADR-0085）：`pak_` 前缀、哈希存储、可选绑定 AgentProfileId 与有效期。
 * 鉴权通过 X-API-Key 头或 Authorization: Bearer pak_...，按与 OAuth 相同的 scope 规则授权。
 */
@Service
public class AppApiKeyService {

    private static final SecureRandom RANDOM = new SecureRandom();

    public record ApiKeyView(long id, String name, String keyPrefix, Long agentProfileId, List<String> scopes,
            boolean enabled, Instant lastUsedAt, Instant expiresAt, Instant createdAt, Instant updatedAt) {}

    public record ApiKeyCreated(ApiKeyView key, String apiKey) {}

    public record Input(String name, Long agentProfileId, List<String> scopes, Boolean enabled,
            Integer expiresInDays) {}

    public record Authentication(long keyId, AuthenticatedUser user, List<String> scopes, Long agentProfileId) {}

    private final AppApiKeyMapper mapper;
    private final AccountApi accountApi;
    private final AgentProfileApi agentProfileApi;

    public AppApiKeyService(AppApiKeyMapper mapper, AccountApi accountApi, AgentProfileApi agentProfileApi) {
        this.mapper = mapper;
        this.accountApi = accountApi;
        this.agentProfileApi = agentProfileApi;
    }

    public PageResult<ApiKeyView> list(long workspaceId, PageQuery query) {
        List<ApiKeyView> items = mapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
        return PageResult.slice(items, query);
    }

    @Transactional
    public ApiKeyCreated create(long workspaceId, long actorId, Input input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String name = Utils.requireText(input.name(), "名称", 100);
        List<String> scopes = OpenPlatformScopes.normalizeScopes(input.scopes());
        Long agentProfileId = validateAgent(workspaceId, input.agentProfileId());
        Instant now = Instant.now();
        int days = input.expiresInDays() == null ? 365 : input.expiresInDays();
        if (days < 1 || days > 3650) {
            throw new IllegalArgumentException("有效期天数需在 1~3650 之间");
        }
        byte[] raw = new byte[24];
        RANDOM.nextBytes(raw);
        String key = "pak_" + HexFormat.of().formatHex(raw);
        AppApiKeyRow row = new AppApiKeyRow();
        row.workspaceId = workspaceId;
        row.name = name;
        row.keyPrefix = key.substring(0, 12);
        row.keyHash = Utils.sha256Hex(key);
        row.agentProfileId = agentProfileId;
        row.scopesJson = Utils.stringifyOrFallback(scopes, "[\"chat\"]");
        row.enabled = true;
        row.expiresAt = now.plus(Duration.ofDays(days));
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        mapper.insert(row);
        AuditChanges.record("api_key", null, snapshot(row));
        return new ApiKeyCreated(toView(row), key);
    }

    @Transactional
    public ApiKeyView update(long workspaceId, long id, Input input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        AppApiKeyRow row = mapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("API Key 不存在：" + id));
        Map<String, Object> before = snapshot(row);
        if (input.name() != null) {
            row.name = Utils.requireText(input.name(), "名称", 100);
        }
        if (input.scopes() != null) {
            List<String> scopes = OpenPlatformScopes.normalizeScopes(input.scopes());
            row.scopesJson = Utils.stringifyOrFallback(scopes, "[\"chat\"]");
        }
        // agentProfileId：null 不变、0 清除绑定、>0 绑定到指定 Agent
        if (input.agentProfileId() != null) {
            if (input.agentProfileId() <= 0) {
                row.agentProfileId = null;
            } else {
                row.agentProfileId = validateAgent(workspaceId, input.agentProfileId());
            }
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        if (input.expiresInDays() != null) {
            int days = input.expiresInDays();
            if (days < 1 || days > 3650) {
                throw new IllegalArgumentException("有效期天数需在 1~3650 之间");
            }
            row.expiresAt = Instant.now().plus(Duration.ofDays(days));
        }
        row.updatedAt = Instant.now();
        mapper.update(row);
        AuditChanges.record("api_key", before, snapshot(row));
        return toView(row);
    }

    @Transactional
    public void delete(long workspaceId, long id) {
        AppApiKeyRow row = mapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("API Key 不存在：" + id));
        mapper.deleteById(id, workspaceId);
        AuditChanges.record("api_key", snapshot(row), null);
    }

    @Transactional(noRollbackFor = UnauthenticatedException.class)
    public Authentication authenticate(String key) {
        if (key == null || !key.startsWith("pak_")) {
            throw new UnauthenticatedException("API Key 无效");
        }
        Instant now = Instant.now();
        AppApiKeyRow row = mapper.findByHash(Utils.sha256Hex(key))
                .orElseThrow(() -> new UnauthenticatedException("API Key 无效"));
        if (row.enabled != null && !row.enabled) {
            throw new UnauthenticatedException("API Key 已失效");
        }
        if (row.expiresAt != null && !row.expiresAt.isAfter(now)) {
            throw new UnauthenticatedException("API Key 已过期");
        }
        AccountApi.MemberDetail creator;
        try {
            creator = accountApi.getMemberDetail(row.workspaceId, row.createdBy);
        } catch (NotFoundException e) {
            throw new UnauthenticatedException("API Key 所属账号不可用");
        }
        if (!"ACTIVE".equals(creator.status())) {
            throw new UnauthenticatedException("API Key 所属账号不可用");
        }
        mapper.touch(row.id, now);
        return new Authentication(row.id, new AuthenticatedUser(creator.userId(), row.workspaceId, creator.role()),
                OpenPlatformScopes.parseScopesJson(row.scopesJson), row.agentProfileId);
    }

    private Long validateAgent(long workspaceId, Long agentProfileId) {
        if (agentProfileId == null || agentProfileId <= 0) {
            return null;
        }
        agentProfileApi.get(workspaceId, agentProfileId);
        return agentProfileId;
    }

    private ApiKeyView toView(AppApiKeyRow row) {
        return new ApiKeyView(row.id, row.name, row.keyPrefix, row.agentProfileId,
                OpenPlatformScopes.parseScopesJson(row.scopesJson), row.enabled == null || row.enabled,
                row.lastUsedAt, row.expiresAt, row.createdAt, row.updatedAt);
    }

    private static Map<String, Object> snapshot(AppApiKeyRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.id);
        out.put("name", row.name);
        out.put("keyPrefix", row.keyPrefix);
        out.put("agentProfileId", row.agentProfileId);
        out.put("scopes", OpenPlatformScopes.parseScopesJson(row.scopesJson));
        out.put("enabled", row.enabled);
        out.put("expiresAt", row.expiresAt);
        out.put("createdBy", row.createdBy);
        return out;
    }
}
