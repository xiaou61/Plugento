package io.github.xiaou61.plugento.account.internal;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.account.api.PersonalAccessTokenApi;
import io.github.xiaou61.plugento.account.api.UnauthenticatedException;
import io.github.xiaou61.plugento.account.internal.persistence.MembershipMapper;
import io.github.xiaou61.plugento.account.internal.persistence.MembershipRow;
import io.github.xiaou61.plugento.account.internal.persistence.PersonalAccessTokenMapper;
import io.github.xiaou61.plugento.account.internal.persistence.PersonalAccessTokenRow;
import io.github.xiaou61.plugento.account.internal.persistence.UserMapper;
import io.github.xiaou61.plugento.account.internal.persistence.UserRow;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Digests;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 个人访问令牌服务（ADR-0068）：明文仅创建时返回一次，库内只存 SHA-256 哈希与前缀。 */
@Service
public class PersonalAccessTokenService implements PersonalAccessTokenApi {

    private final PersonalAccessTokenMapper mapper;
    private final UserMapper userMapper;
    private final MembershipMapper membershipMapper;
    private final SecureRandom random = new SecureRandom();

    public PersonalAccessTokenService(PersonalAccessTokenMapper mapper, UserMapper userMapper,
            MembershipMapper membershipMapper) {
        this.mapper = mapper;
        this.userMapper = userMapper;
        this.membershipMapper = membershipMapper;
    }

    @Override
    @Transactional
    public TokenCreated create(long workspaceId, long actorId, String name, List<String> scopes, Instant expiresAt) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty() || cleanName.length() > 100) {
            throw new IllegalArgumentException("令牌名称不能为空且不超过 100 字符");
        }
        List<String> cleanScopes = normalizeScopes(scopes);
        Instant now = Instant.now();
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw new IllegalArgumentException("有效期必须晚于当前时间");
        }
        byte[] raw = new byte[24];
        random.nextBytes(raw);
        String token = "pat_" + HexFormat.of().formatHex(raw);
        String prefix = token.substring(0, 12);
        PersonalAccessTokenRow row = new PersonalAccessTokenRow();
        row.workspaceId = workspaceId;
        row.userId = actorId;
        row.name = cleanName;
        row.tokenPrefix = prefix;
        row.tokenHash = Digests.sha256Hex(token);
        row.scopesJson = Json.stringifyOrFallback(cleanScopes, "[\"read\"]");
        row.enabled = true;
        row.expiresAt = expiresAt;
        row.createdAt = now;
        mapper.insert(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", row.id);
        after.put("name", cleanName);
        after.put("tokenPrefix", prefix);
        after.put("scopes", cleanScopes);
        after.put("expiresAt", expiresAt);
        AuditChanges.record("pat", null, after);
        return new TokenCreated(row.id, row.name, prefix, token, cleanScopes, expiresAt, now);
    }

    @Override
    public List<TokenView> list(long workspaceId, long userId) {
        return mapper.listByUser(workspaceId, userId).stream()
                .map(row -> new TokenView(row.id, row.name, row.tokenPrefix, parseScopes(row.scopesJson),
                        row.enabled == null || row.enabled, row.lastUsedAt, row.expiresAt, row.createdAt))
                .toList();
    }

    @Override
    @Transactional
    public void revoke(long workspaceId, long tokenId, long actorId, boolean admin) {
        PersonalAccessTokenRow row = mapper.findById(tokenId, workspaceId)
                .orElseThrow(() -> new NotFoundException("访问令牌不存在：" + tokenId));
        if (!admin && row.userId != actorId) {
            throw new NotFoundException("访问令牌不存在：" + tokenId);
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("id", row.id);
        before.put("name", row.name);
        before.put("tokenPrefix", row.tokenPrefix);
        before.put("userId", row.userId);
        mapper.deleteById(tokenId, workspaceId);
        AuditChanges.record("pat", before, null);
    }

    @Override
    @Transactional(noRollbackFor = UnauthenticatedException.class)
    public TokenAuthentication authenticate(String token) {
        if (token == null || !token.startsWith("pat_")) {
            throw new UnauthenticatedException("访问令牌无效");
        }
        Instant now = Instant.now();
        PersonalAccessTokenRow row = mapper.findByHash(Digests.sha256Hex(token))
                .orElseThrow(() -> new UnauthenticatedException("访问令牌无效"));
        if (row.enabled != null && !row.enabled) {
            throw new UnauthenticatedException("访问令牌已失效");
        }
        if (row.expiresAt != null && !row.expiresAt.isAfter(now)) {
            throw new UnauthenticatedException("访问令牌已过期");
        }
        UserRow user = userMapper.findById(row.userId)
                .orElseThrow(() -> new UnauthenticatedException("访问令牌无效"));
        if (!"ACTIVE".equals(user.status)) {
            throw new UnauthenticatedException("账号不可用");
        }
        MembershipRow membership = membershipMapper.findByUserAndWorkspace(row.userId, row.workspaceId)
                .orElseThrow(() -> new UnauthenticatedException("账号未加入该工作区"));
        mapper.touch(row.id, row.workspaceId, now);
        return new TokenAuthentication(row.id,
                new AuthenticatedUser(user.id, membership.workspaceId, membership.role),
                parseScopes(row.scopesJson));
    }

    private static List<String> normalizeScopes(List<String> scopes) {
        List<String> out = new ArrayList<>();
        if (scopes != null) {
            for (String scope : scopes) {
                String value = scope == null ? "" : scope.trim().toLowerCase(Locale.ROOT);
                if (value.isEmpty()) {
                    continue;
                }
                if (!"read".equals(value) && !"write".equals(value)) {
                    throw new IllegalArgumentException("scope 仅支持 read / write");
                }
                if (!out.contains(value)) {
                    out.add(value);
                }
            }
        }
        if (out.isEmpty()) {
            out.add("read");
        }
        if (out.contains("write") && !out.contains("read")) {
            out.add(0, "read");
        }
        return out;
    }

    private static List<String> parseScopes(String json) {
        if (json == null || json.isBlank()) {
            return List.of("read");
        }
        List<String> out = new ArrayList<>();
        try {
            JsonNode node = Json.mapper().readTree(json);
            if (node != null && node.isArray()) {
                for (JsonNode item : node) {
                    String value = item.asText("").trim().toLowerCase(Locale.ROOT);
                    if (("read".equals(value) || "write".equals(value)) && !out.contains(value)) {
                        out.add(value);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            return List.of("read");
        }
        return out.isEmpty() ? List.of("read") : out;
    }
}
