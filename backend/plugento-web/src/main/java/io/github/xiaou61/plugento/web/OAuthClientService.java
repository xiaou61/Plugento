package io.github.xiaou61.plugento.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.account.api.UnauthenticatedException;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.web.persistence.OAuthAccessTokenMapper;
import io.github.xiaou61.plugento.web.persistence.OAuthAccessTokenRow;
import io.github.xiaou61.plugento.web.persistence.OAuthClientMapper;
import io.github.xiaou61.plugento.web.persistence.OAuthClientRow;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * OAuth2 应用（client_credentials，ADR-0085）：管理 OAuth 客户端、签发/校验访问令牌。
 * clientSecret 与 access token 明文只在创建/签发时返回一次，库内只存 SHA-256 哈希与前缀；
 * 服务身份沿用客户端创建者在工作区的成员身份（同 PAT 的 AuthenticatedUser 构造方式）。
 */
@Service
public class OAuthClientService {

    public static final long ACCESS_TOKEN_TTL_SECONDS = 3600;
    private static final SecureRandom RANDOM = new SecureRandom();

    public record OAuthClientView(long id, String name, String clientId, String secretPrefix,
            List<String> scopes, boolean enabled, Instant lastUsedAt, Instant createdAt, Instant updatedAt) {}

    public record OAuthClientCreated(OAuthClientView client, String clientSecret) {}

    public record TokenResponse(@JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") long expiresIn,
            String scope) {}

    public record Authentication(long tokenId, long clientId, AuthenticatedUser user, List<String> scopes) {}

    private final OAuthClientMapper clientMapper;
    private final OAuthAccessTokenMapper tokenMapper;
    private final AccountApi accountApi;

    public OAuthClientService(OAuthClientMapper clientMapper, OAuthAccessTokenMapper tokenMapper,
            AccountApi accountApi) {
        this.clientMapper = clientMapper;
        this.tokenMapper = tokenMapper;
        this.accountApi = accountApi;
    }

    public PageResult<OAuthClientView> list(long workspaceId, PageQuery query) {
        List<OAuthClientView> items = clientMapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
        return PageResult.slice(items, query);
    }

    @Transactional
    public OAuthClientCreated create(long workspaceId, long actorId, String name, List<String> scopes) {
        String cleanName = Utils.requireText(name, "名称", 100);
        List<String> cleanScopes = OpenPlatformScopes.normalizeScopes(scopes);
        Instant now = Instant.now();
        byte[] idBytes = new byte[12];
        byte[] secretBytes = new byte[32];
        RANDOM.nextBytes(idBytes);
        RANDOM.nextBytes(secretBytes);
        String clientId = "plg_" + HexFormat.of().formatHex(idBytes);
        String clientSecret = "ocs_" + HexFormat.of().formatHex(secretBytes);
        OAuthClientRow row = new OAuthClientRow();
        row.workspaceId = workspaceId;
        row.name = cleanName;
        row.clientId = clientId;
        row.secretPrefix = clientSecret.substring(0, 12);
        row.secretHash = Utils.sha256Hex(clientSecret);
        row.scopesJson = Utils.stringifyOrFallback(cleanScopes, "[\"chat\"]");
        row.enabled = true;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        clientMapper.insert(row);
        Map<String, Object> after = snapshot(row);
        AuditChanges.record("oauth_client", null, after);
        return new OAuthClientCreated(toView(row), clientSecret);
    }

    @Transactional
    public OAuthClientView update(long workspaceId, long id, String name, List<String> scopes, Boolean enabled) {
        OAuthClientRow row = clientMapper.findInWorkspace(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("OAuth 应用不存在：" + id));
        Map<String, Object> before = snapshot(row);
        if (name != null) {
            row.name = Utils.requireText(name, "名称", 100);
        }
        if (scopes != null) {
            List<String> cleanScopes = OpenPlatformScopes.normalizeScopes(scopes);
            row.scopesJson = Utils.stringifyOrFallback(cleanScopes, "[\"chat\"]");
        }
        if (enabled != null) {
            row.enabled = enabled;
        }
        row.updatedAt = Instant.now();
        clientMapper.update(row);
        AuditChanges.record("oauth_client", before, snapshot(row));
        return toView(row);
    }

    @Transactional
    public void delete(long workspaceId, long id) {
        OAuthClientRow row = clientMapper.findInWorkspace(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("OAuth 应用不存在：" + id));
        tokenMapper.deleteByClientId(row.id);
        clientMapper.deleteById(id, workspaceId);
        AuditChanges.record("oauth_client", snapshot(row), null);
    }

    /** 客户端凭证换取 Bearer 访问令牌（grant_type=client_credentials）。 */
    @Transactional
    public TokenResponse issueToken(String clientId, String clientSecret, List<String> requestedScopes) {
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            throw new UnauthenticatedException("客户端凭证无效");
        }
        OAuthClientRow client = clientMapper.findByClientId(clientId.trim())
                .orElseThrow(() -> new UnauthenticatedException("客户端凭证无效"));
        if (!secretMatches(client.secretHash, clientSecret)) {
            throw new UnauthenticatedException("客户端凭证无效");
        }
        if (client.enabled != null && !client.enabled) {
            throw new UnauthenticatedException("OAuth 应用已停用");
        }
        requireActiveCreator(client);
        List<String> clientScopes = OpenPlatformScopes.parseScopesJson(client.scopesJson);
        List<String> granted = OpenPlatformScopes.narrowScopes(clientScopes, requestedScopes);
        Instant now = Instant.now();
        byte[] raw = new byte[24];
        RANDOM.nextBytes(raw);
        String token = "oat_" + HexFormat.of().formatHex(raw);
        OAuthAccessTokenRow tokenRow = new OAuthAccessTokenRow();
        tokenRow.clientId = client.id;
        tokenRow.workspaceId = client.workspaceId;
        tokenRow.tokenPrefix = token.substring(0, 12);
        tokenRow.tokenHash = Utils.sha256Hex(token);
        tokenRow.scopesJson = Utils.stringifyOrFallback(granted, "[\"chat\"]");
        tokenRow.expiresAt = now.plusSeconds(ACCESS_TOKEN_TTL_SECONDS);
        tokenRow.createdAt = now;
        tokenMapper.insert(tokenRow);
        clientMapper.touchLastUsed(client.id, now);
        return new TokenResponse(token, "Bearer", ACCESS_TOKEN_TTL_SECONDS, String.join(" ", granted));
    }

    @Transactional(noRollbackFor = UnauthenticatedException.class)
    public Authentication authenticateAccessToken(String token) {
        if (token == null || !token.startsWith("oat_")) {
            throw new UnauthenticatedException("访问令牌无效");
        }
        Instant now = Instant.now();
        OAuthAccessTokenRow row = tokenMapper.findByHash(Utils.sha256Hex(token))
                .orElseThrow(() -> new UnauthenticatedException("访问令牌无效"));
        if (row.revokedAt != null) {
            throw new UnauthenticatedException("访问令牌已吊销");
        }
        if (row.expiresAt == null || !row.expiresAt.isAfter(now)) {
            throw new UnauthenticatedException("访问令牌已过期");
        }
        OAuthClientRow client = clientMapper.findById(row.clientId)
                .orElseThrow(() -> new UnauthenticatedException("访问令牌无效"));
        if (client.enabled != null && !client.enabled) {
            throw new UnauthenticatedException("OAuth 应用已停用");
        }
        AccountApi.MemberDetail creator = requireActiveCreator(client);
        tokenMapper.touch(row.id, now);
        clientMapper.touchLastUsed(client.id, now);
        return new Authentication(row.id, client.id,
                new AuthenticatedUser(creator.userId(), client.workspaceId, creator.role()),
                OpenPlatformScopes.parseScopesJson(row.scopesJson));
    }

    private AccountApi.MemberDetail requireActiveCreator(OAuthClientRow client) {
        AccountApi.MemberDetail detail;
        try {
            detail = accountApi.getMemberDetail(client.workspaceId, client.createdBy);
        } catch (NotFoundException e) {
            throw new UnauthenticatedException("客户端所属账号不可用");
        }
        if (!"ACTIVE".equals(detail.status())) {
            throw new UnauthenticatedException("客户端所属账号不可用");
        }
        return detail;
    }

    private static boolean secretMatches(String expectedHash, String secret) {
        if (expectedHash == null) {
            return false;
        }
        byte[] expected = expectedHash.getBytes(StandardCharsets.UTF_8);
        byte[] actual = Utils.sha256Hex(secret.trim()).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }

    private OAuthClientView toView(OAuthClientRow row) {
        return new OAuthClientView(row.id, row.name, row.clientId, row.secretPrefix,
                OpenPlatformScopes.parseScopesJson(row.scopesJson), row.enabled == null || row.enabled,
                row.lastUsedAt, row.createdAt, row.updatedAt);
    }

    private static Map<String, Object> snapshot(OAuthClientRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.id);
        out.put("name", row.name);
        out.put("clientId", row.clientId);
        out.put("secretPrefix", row.secretPrefix);
        out.put("scopes", OpenPlatformScopes.parseScopesJson(row.scopesJson));
        out.put("enabled", row.enabled);
        out.put("createdBy", row.createdBy);
        return out;
    }
}
