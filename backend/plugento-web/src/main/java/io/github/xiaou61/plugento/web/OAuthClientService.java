package io.github.xiaou61.plugento.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.account.api.UnauthenticatedException;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    /** RFC 8693 Token Exchange grant type 与令牌类型。 */
    public static final String TOKEN_EXCHANGE_GRANT = "urn:ietf:params:oauth:grant-type:token-exchange";
    public static final String TOKEN_TYPE_ACCESS = "urn:ietf:params:oauth:token-type:access_token";
    public static final String TOKEN_TYPE_JWT = "urn:ietf:params:oauth:token-type:jwt";
    public static final String TOKEN_TYPE_AGENT = "urn:aauth:token-type:agent_token";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record OAuthClientView(long id, String name, String clientId, String secretPrefix,
            List<String> scopes, boolean enabled, Instant lastUsedAt, Instant createdAt, Instant updatedAt) {}

    public record OAuthClientCreated(OAuthClientView client, String clientSecret) {}

    public record TokenResponse(@JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") long expiresIn,
            String scope) {}

    /** RFC 8693 Token Exchange 请求（actor_tokens 仅 AAuth 草案兼容开启时支持）。 */
    public record TokenExchangeRequest(String subjectToken, String subjectTokenType, String actorToken,
            String actorTokenType, List<String> scopes, String audience, String requestedTokenType) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TokenExchangeResponse(@JsonProperty("access_token") String accessToken,
            @JsonProperty("issued_token_type") String issuedTokenType,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") long expiresIn,
            String scope,
            @JsonProperty("agent_token") String agentToken,
            @JsonProperty("agent_token_type") String agentTokenType) {}

    public record Authentication(long tokenId, long clientId, AuthenticatedUser user, List<String> scopes) {}

    private final OAuthClientMapper clientMapper;
    private final OAuthAccessTokenMapper tokenMapper;
    private final AccountApi accountApi;
    private final AgentIdentityApi agentIdentityApi;
    private final PlatformSettingsApi settingsApi;
    private final AuditLogApi auditLogApi;

    public OAuthClientService(OAuthClientMapper clientMapper, OAuthAccessTokenMapper tokenMapper,
            AccountApi accountApi, AgentIdentityApi agentIdentityApi, PlatformSettingsApi settingsApi,
            AuditLogApi auditLogApi) {
        this.clientMapper = clientMapper;
        this.tokenMapper = tokenMapper;
        this.accountApi = accountApi;
        this.agentIdentityApi = agentIdentityApi;
        this.settingsApi = settingsApi;
        this.auditLogApi = auditLogApi;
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
        OAuthClientRow client = authenticateClient(clientId, clientSecret);
        List<String> clientScopes = OpenPlatformScopes.parseScopesJson(client.scopesJson);
        List<String> granted = OpenPlatformScopes.narrowScopes(clientScopes, requestedScopes);
        String token = insertAccessToken(client, granted, null);
        return new TokenResponse(token, "Bearer", ACCESS_TOKEN_TTL_SECONDS, String.join(" ", granted));
    }

    /**
     * OAuth Token Exchange（RFC 8693，ADR-0104）：以现有 oat_ access token 为 subject_token，
     * 签发收窄 scope 的新访问令牌；actor_token 仅当工作区开启 AAuth 兼容（agentIdentity.aauthCompat）时接受
     * 由 Agent 工作负载身份签名的 agent_token（compact JWS）。不依赖 AAuth 草案，标准 RFC 8693 流程默认可用。
     */
    @Transactional
    public TokenExchangeResponse exchangeToken(String clientId, String clientSecret, TokenExchangeRequest request) {
        OAuthClientRow client = authenticateClient(clientId, clientSecret);
        if (request == null || request.subjectToken() == null || request.subjectToken().isBlank()) {
            throw new IllegalArgumentException("Token Exchange 缺少 subject_token");
        }
        if (request.subjectTokenType() != null && !request.subjectTokenType().isBlank()
                && !TOKEN_TYPE_ACCESS.equals(request.subjectTokenType().trim())) {
            throw new IllegalArgumentException("仅支持 subject_token_type=" + TOKEN_TYPE_ACCESS);
        }
        Authentication subject = authenticateAccessToken(request.subjectToken().trim());
        if (subject.user().workspaceId() != client.workspaceId) {
            throw new IllegalArgumentException("subject_token 与客户端不属于同一工作区");
        }
        List<String> clientScopes = OpenPlatformScopes.parseScopesJson(client.scopesJson);
        List<String> subjectScopes = subject.scopes();
        List<String> granted = narrowExchangeScopes(clientScopes, subjectScopes, request.scopes());

        boolean aauthCompat = settingsApi.getBoolean(client.workspaceId, "agentIdentity.aauthCompat");
        String audience = request.audience() == null || request.audience().isBlank() ? null
                : request.audience().trim();
        Long actorAgentProfileId = null;
        String actorKid = null;
        if (request.actorToken() != null && !request.actorToken().isBlank()) {
            if (!aauthCompat) {
                throw new IllegalArgumentException("未开启 AAuth 草案兼容（agentIdentity.aauthCompat），不接受 actor_token");
            }
            if (request.actorTokenType() != null && !request.actorTokenType().isBlank()
                    && !TOKEN_TYPE_JWT.equals(request.actorTokenType().trim())
                    && !TOKEN_TYPE_AGENT.equals(request.actorTokenType().trim())) {
                throw new IllegalArgumentException("不支持的 actor_token_type：" + request.actorTokenType());
            }
            AgentIdentityApi.VerifiedAgentToken verified = agentIdentityApi.verifyAgentToken(
                    request.actorToken().trim(), audience);
            if (verified.workspaceId() != client.workspaceId) {
                throw new IllegalArgumentException("actor_token 与客户端不属于同一工作区");
            }
            actorAgentProfileId = verified.agentProfileId();
            actorKid = verified.kid();
        }

        String requestedType = request.requestedTokenType() == null || request.requestedTokenType().isBlank()
                ? TOKEN_TYPE_ACCESS : request.requestedTokenType().trim();
        boolean wantsJwt = TOKEN_TYPE_JWT.equals(requestedType) || TOKEN_TYPE_AGENT.equals(requestedType);
        if (!wantsJwt && !TOKEN_TYPE_ACCESS.equals(requestedType)) {
            throw new IllegalArgumentException("不支持的 requested_token_type：" + requestedType);
        }
        if (wantsJwt && (!aauthCompat || actorAgentProfileId == null)) {
            throw new IllegalArgumentException("仅开启 AAuth 兼容并携带 actor_token 时才可签发 agent_token（JWT）");
        }

        Map<String, Object> delegation = new LinkedHashMap<>();
        delegation.put("grantType", TOKEN_EXCHANGE_GRANT);
        delegation.put("subjectUserId", subject.user().userId());
        delegation.put("subjectTokenId", subject.tokenId());
        if (actorAgentProfileId != null) {
            delegation.put("actorAgentProfileId", actorAgentProfileId);
            delegation.put("actorKid", actorKid);
        }
        if (audience != null) {
            delegation.put("audience", audience);
        }
        delegation.put("scopes", granted);
        String delegationJson = Utils.stringify(delegation);

        String issuedToken;
        String issuedTokenType;
        String extraAgentToken = null;
        if (wantsJwt) {
            issuedToken = agentIdentityApi.issueAgentToken(client.workspaceId, actorAgentProfileId,
                    audience == null ? "plugento" : audience, ACCESS_TOKEN_TTL_SECONDS);
            issuedTokenType = requestedType;
        } else {
            issuedToken = insertAccessToken(client, granted, delegationJson);
            issuedTokenType = TOKEN_TYPE_ACCESS;
            if (aauthCompat && actorAgentProfileId != null) {
                extraAgentToken = agentIdentityApi.issueAgentToken(client.workspaceId, actorAgentProfileId,
                        audience == null ? "plugento" : audience, ACCESS_TOKEN_TTL_SECONDS);
            }
        }
        auditExchange(client, subject, actorAgentProfileId, actorKid, audience, granted, issuedTokenType);
        return new TokenExchangeResponse(issuedToken, issuedTokenType, "Bearer", ACCESS_TOKEN_TTL_SECONDS,
                String.join(" ", granted), extraAgentToken,
                extraAgentToken == null ? null : TOKEN_TYPE_AGENT);
    }

    private OAuthClientRow authenticateClient(String clientId, String clientSecret) {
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
        return client;
    }

    private String insertAccessToken(OAuthClientRow client, List<String> granted, String delegationJson) {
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
        tokenRow.delegationJson = delegationJson;
        tokenRow.expiresAt = now.plusSeconds(ACCESS_TOKEN_TTL_SECONDS);
        tokenRow.createdAt = now;
        tokenMapper.insert(tokenRow);
        clientMapper.touchLastUsed(client.id, now);
        return token;
    }

    private static List<String> narrowExchangeScopes(List<String> clientScopes, List<String> subjectScopes,
            List<String> requested) {
        List<String> allowed = new ArrayList<>();
        for (String scope : OpenPlatformScopes.ALLOWED) {
            if (clientScopes.contains(scope) && subjectScopes.contains(scope)) {
                allowed.add(scope);
            }
        }
        if (allowed.isEmpty()) {
            throw new IllegalArgumentException("subject_token 与客户端没有可用的共同 scope");
        }
        if (requested == null || requested.isEmpty()) {
            return allowed;
        }
        List<String> normalized = OpenPlatformScopes.normalizeScopes(requested);
        Set<String> allowedSet = new LinkedHashSet<>(allowed);
        for (String scope : normalized) {
            if (!allowedSet.contains(scope)) {
                throw new IllegalArgumentException("请求的 scope 超出 subject_token 或客户端允许范围：" + scope);
            }
        }
        return normalized;
    }

    private void auditExchange(OAuthClientRow client, Authentication subject, Long actorAgentProfileId,
            String actorKid, String audience, List<String> granted, String issuedTokenType) {
        try {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("grantType", TOKEN_EXCHANGE_GRANT);
            detail.put("subjectUserId", subject.user().userId());
            detail.put("subjectTokenId", subject.tokenId());
            if (actorAgentProfileId != null) {
                detail.put("actorAgentProfileId", actorAgentProfileId);
                detail.put("actorKid", actorKid);
            }
            if (audience != null) {
                detail.put("audience", audience);
            }
            detail.put("scopes", granted);
            detail.put("issuedTokenType", issuedTokenType);
            auditLogApi.record(new AuditLogApi.AuditLogEntry(client.workspaceId, subject.user().userId(),
                    "oauth-client:" + client.clientId, client.name, "SERVICE", "oauth.token.exchange",
                    "OAuth Token Exchange（RFC 8693）", "POST", "/api/v1/oauth/token", "oauth-client",
                    String.valueOf(client.id), 200, true, null, null, Utils.stringifyOrFallback(detail, "{}"),
                    null, null));
        } catch (RuntimeException ignored) {
            // 审计失败不影响令牌签发
        }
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
