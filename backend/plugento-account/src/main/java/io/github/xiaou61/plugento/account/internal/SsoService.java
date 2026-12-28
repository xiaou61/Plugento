package io.github.xiaou61.plugento.account.internal;

import io.github.xiaou61.plugento.account.api.SessionLogin;
import io.github.xiaou61.plugento.account.api.SsoApi;
import io.github.xiaou61.plugento.account.api.UnauthenticatedException;
import io.github.xiaou61.plugento.account.internal.persistence.ExternalIdentityMapper;
import io.github.xiaou61.plugento.account.internal.persistence.ExternalIdentityRow;
import io.github.xiaou61.plugento.account.internal.persistence.MembershipMapper;
import io.github.xiaou61.plugento.account.internal.persistence.MembershipRow;
import io.github.xiaou61.plugento.account.internal.persistence.SsoLoginStateMapper;
import io.github.xiaou61.plugento.account.internal.persistence.SsoLoginStateRow;
import io.github.xiaou61.plugento.account.internal.persistence.SsoProviderMapper;
import io.github.xiaou61.plugento.account.internal.persistence.SsoProviderRow;
import io.github.xiaou61.plugento.account.internal.persistence.UserMapper;
import io.github.xiaou61.plugento.account.internal.persistence.UserRow;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Digests;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.identity.ExternalIdentityResolver;
import io.github.xiaou61.plugento.kernel.api.identity.WeComCredentialProvider;
import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 企业身份联合：通用 OIDC（Authorization Code + PKCE）与企业微信网页授权，登录后签发本地不透明会话。 */
@Service
public class SsoService implements SsoApi, ExternalIdentityResolver, WeComCredentialProvider {

    private static final Pattern PROVIDER_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{1,63}$");
    private static final List<String> KINDS = List.of("oidc", "wecom");
    private static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(8);
    private static final long METADATA_CACHE_TTL_MS = 10 * 60_000L;
    private static final int METADATA_CACHE_MAX = 64;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final SsoProviderMapper providerMapper;
    private final ExternalIdentityMapper identityMapper;
    private final SsoLoginStateMapper stateMapper;
    private final UserMapper userMapper;
    private final MembershipMapper membershipMapper;
    private final LocalAccountService accountService;
    private final SecretCipher secretCipher;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    // OIDC 发现文档（issuer/.well-known/openid-configuration）短期缓存，避免每次登录都发一次外网请求
    private final Map<String, CachedMetadata> metadataCache = new java.util.concurrent.ConcurrentHashMap<>();

    private record CachedMetadata(JsonNode node, long expiresAt) {}

    public SsoService(SsoProviderMapper providerMapper, ExternalIdentityMapper identityMapper,
            SsoLoginStateMapper stateMapper, UserMapper userMapper, MembershipMapper membershipMapper,
            LocalAccountService accountService, SecretCipher secretCipher) {
        this.providerMapper = providerMapper;
        this.identityMapper = identityMapper;
        this.stateMapper = stateMapper;
        this.userMapper = userMapper;
        this.membershipMapper = membershipMapper;
        this.accountService = accountService;
        this.secretCipher = secretCipher;
    }

    @Override
    public List<PublicProvider> listLoginProviders() {
        return providerMapper.listEnabled().stream()
                .map(row -> new PublicProvider(row.providerKey, row.kind, row.name))
                .toList();
    }

    @Override
    public String buildAuthorizeUrl(String key, String returnTo, String redirectUri) {
        SsoProviderRow row = enabledByKey(key);
        Map<String, Object> config = configOf(row);
        String state = randomToken(32);
        String verifier = randomToken(48);
        SsoLoginStateRow stateRow = new SsoLoginStateRow();
        stateRow.stateHash = Digests.sha256Hex(state);
        stateRow.providerId = row.id;
        stateRow.returnTo = safeReturnTo(returnTo);
        stateRow.redirectUri = truncate(redirectUri, 500);
        stateRow.codeVerifier = verifier;
        stateRow.expiresAt = Instant.now().plus(STATE_TTL);
        stateRow.createdAt = Instant.now();
        try {
            stateMapper.deleteExpired(Instant.now());
        } catch (RuntimeException ignored) {
            // 过期登录态清理是尽力而为：并发登录时 DELETE 与 INSERT 偶发死锁，不能让本次登录失败
        }
        stateMapper.insert(stateRow);

        Map<String, String> params = new LinkedHashMap<>();
        if ("wecom".equals(row.kind)) {
            params.put("appid", cfgStr(config, "corpId"));
            params.put("redirect_uri", redirectUri);
            params.put("response_type", "code");
            params.put("scope", "snsapi_base");
            params.put("state", state);
            String endpoint = cfgStr(config, "authorizeEndpoint");
            if (endpoint.isBlank()) {
                endpoint = "https://open.weixin.qq.com/connect/oauth2/authorize";
            }
            String url = appendQuery(endpoint, params);
            if (endpoint.contains("open.weixin.qq.com/connect/oauth2/authorize")) {
                url += "#wechat_redirect";
            }
            return url;
        }

        JsonNode metadata = oidcMetadata(config);
        String authorizationEndpoint = text(metadata, "authorization_endpoint");
        if (authorizationEndpoint.isBlank()) {
            throw new UnauthenticatedException("OIDC Provider 未返回 authorization_endpoint");
        }
        params.put("response_type", "code");
        params.put("client_id", cfgStr(config, "clientId"));
        params.put("redirect_uri", redirectUri);
        params.put("scope", cfgStr(config, "scopes"));
        params.put("state", state);
        params.put("code_challenge", pkceChallenge(verifier));
        params.put("code_challenge_method", "S256");
        return appendQuery(authorizationEndpoint, params);
    }

    @Override
    @Transactional
    public CallbackResult completeLogin(String key, String code, String state, String ip, String userAgent) {
        if (code == null || code.isBlank() || state == null || state.isBlank()) {
            throw new UnauthenticatedException("登录回调参数不完整");
        }
        SsoProviderRow row = enabledByKey(key);
        SsoLoginStateRow stateRow = stateMapper.findByHash(Digests.sha256Hex(state))
                .orElseThrow(() -> new UnauthenticatedException("登录状态无效或已过期，请重新登录"));
        if (!Objects.equals(stateRow.providerId, row.id)) {
            throw new UnauthenticatedException("登录状态与身份提供方不匹配");
        }
        stateMapper.deleteByHash(stateRow.stateHash);
        if (stateRow.expiresAt == null || stateRow.expiresAt.isBefore(Instant.now())) {
            throw new UnauthenticatedException("登录状态已过期，请重新登录");
        }
        Map<String, Object> config = configOf(row);
        String secret = decryptSecret(row);
        Claims claims = "wecom".equals(row.kind)
                ? fetchWeComClaims(config, secret, code)
                : fetchOidcClaims(config, secret, code, stateRow.redirectUri, stateRow.codeVerifier);
        return new CallbackResult(loginOrProvision(row, config, claims, ip, userAgent), stateRow.returnTo);
    }

    @Override
    public List<ProviderView> listProviders(long workspaceId) {
        return providerMapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
    }

    @Override
    @Transactional
    public ProviderView createProvider(long workspaceId, long actorId, ProviderInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String key = input.key() == null ? "" : input.key().trim();
        if (!PROVIDER_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("providerKey 必须为小写字母、数字与连字符（2~64 位）");
        }
        String kind = normalizeKind(input.kind());
        String name = requireText(input.name(), "name", 100);
        if (providerMapper.findByKey(key).isPresent()) {
            throw new IllegalArgumentException("providerKey 已存在：" + key);
        }
        Map<String, Object> config = validateConfig(kind, input.config());
        String secret = trimToNull(input.secret());
        if ("wecom".equals(kind) && secret == null) {
            throw new IllegalArgumentException("企业微信登录需要填写应用 Secret");
        }
        Instant now = Instant.now();
        SsoProviderRow row = new SsoProviderRow();
        row.workspaceId = workspaceId;
        row.providerKey = key;
        row.kind = kind;
        row.name = name;
        row.enabled = input.enabled() == null || input.enabled();
        row.configJson = Json.stringify(config);
        row.secretEnc = secret == null ? null : secretCipher.encrypt(secret);
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        providerMapper.insert(row);
        metadataCache.clear();
        Map<String, Object> after = snapshot(row);
        after.put("id", row.id);
        AuditChanges.record(null, after);
        return toView(row);
    }

    @Override
    @Transactional
    public ProviderView updateProvider(long workspaceId, long id, ProviderInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        SsoProviderRow row = providerMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("身份提供方不存在：" + id));
        Map<String, Object> before = snapshot(row);
        if (input.name() != null) {
            row.name = requireText(input.name(), "name", 100);
        }
        if (input.config() != null) {
            row.configJson = Json.stringify(validateConfig(row.kind, input.config()));
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        String secret = trimToNull(input.secret());
        if (secret != null) {
            row.secretEnc = secretCipher.encrypt(secret);
        }
        row.updatedAt = Instant.now();
        providerMapper.update(row);
        metadataCache.clear();
        AuditChanges.record(before, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public void deleteProvider(long workspaceId, long id) {
        SsoProviderRow row = providerMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("身份提供方不存在：" + id));
        providerMapper.delete(id, workspaceId);
        metadataCache.clear();
        AuditChanges.record(snapshot(row), null);
    }

    // ---------- OIDC / WeCom protocol ----------

    private record Claims(String issuer, String subject, String email, String displayName, String usernameHint) {}

    private Claims fetchOidcClaims(Map<String, Object> config, String secret, String code,
            String redirectUri, String verifier) {
        JsonNode metadata = oidcMetadata(config);
        String tokenEndpoint = text(metadata, "token_endpoint");
        String userinfoEndpoint = text(metadata, "userinfo_endpoint");
        if (tokenEndpoint.isBlank() || userinfoEndpoint.isBlank()) {
            throw new UnauthenticatedException("OIDC Provider 未返回 token_endpoint 或 userinfo_endpoint");
        }
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", redirectUri);
        form.put("client_id", cfgStr(config, "clientId"));
        if (secret != null && !secret.isBlank()) {
            form.put("client_secret", secret);
        }
        if (verifier != null && !verifier.isBlank()) {
            form.put("code_verifier", verifier);
        }
        JsonNode token = postForm(URI.create(tokenEndpoint), form);
        String accessToken = text(token, "access_token");
        if (accessToken.isBlank()) {
            throw new UnauthenticatedException("OIDC 令牌换取失败");
        }
        JsonNode idTokenClaims = null;
        String idToken = text(token, "id_token");
        if (!idToken.isBlank()) {
            idTokenClaims = verifyIdToken(config, idToken, metadata);
        }
        JsonNode userinfo = getJson(URI.create(userinfoEndpoint),
                Map.of("Authorization", "Bearer " + accessToken, "Accept", "application/json"));
        JsonNode claimsSource = idTokenClaims != null ? idTokenClaims : userinfo;
        String subject = claim(claimsSource, claimName(config, "subjectClaim", "sub"));
        if (subject.isBlank()) {
            subject = claim(userinfo, claimName(config, "subjectClaim", "sub"));
        }
        if (subject.isBlank()) {
            throw new UnauthenticatedException("OIDC 用户信息缺少 subject");
        }
        if (idTokenClaims != null) {
            String userinfoSub = claim(userinfo, claimName(config, "subjectClaim", "sub"));
            if (!userinfoSub.isBlank() && !subject.equals(userinfoSub)) {
                throw new UnauthenticatedException("OIDC id_token 与用户信息 subject 不一致");
            }
        }
        String email = trimToNull(firstNonBlank(claim(claimsSource, claimName(config, "emailClaim", "email")),
                claim(userinfo, claimName(config, "emailClaim", "email"))));
        String displayName = trimToNull(firstNonBlank(claim(claimsSource, claimName(config, "nameClaim", "name")),
                claim(userinfo, claimName(config, "nameClaim", "name"))));
        if (displayName == null) {
            displayName = trimToNull(firstNonBlank(claim(claimsSource, "preferred_username"),
                    claim(userinfo, "preferred_username")));
        }
        String usernameHint = trimToNull(firstNonBlank(
                claim(claimsSource, claimName(config, "usernameClaim", "preferred_username")),
                claim(userinfo, claimName(config, "usernameClaim", "preferred_username"))));
        if (usernameHint == null && email != null && email.contains("@")) {
            usernameHint = email.substring(0, email.indexOf('@'));
        }
        enforceAllowedDomains(config, email);
        return new Claims(cfgStr(config, "issuer").replaceAll("/+$", ""), subject, email,
                displayName == null ? subject : displayName, usernameHint);
    }

    /** 当令牌响应包含 id_token 时，按其 jwks_uri 校验 RS256 签名以及 iss/aud/exp。 */
    private JsonNode verifyIdToken(Map<String, Object> config, String idToken, JsonNode metadata) {
        String[] parts = idToken.split("\\.");
        if (parts.length != 3) {
            throw new UnauthenticatedException("OIDC id_token 格式无效");
        }
        JsonNode header;
        JsonNode payload;
        try {
            byte[] headerBytes = Base64.getUrlDecoder().decode(parts[0]);
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            byte[] signatureBytes = Base64.getUrlDecoder().decode(parts[2]);
            header = Json.mapper().readTree(headerBytes);
            payload = Json.mapper().readTree(payloadBytes);
            String alg = text(header, "alg");
            if (!"RS256".equals(alg)) {
                throw new UnauthenticatedException("OIDC id_token 不支持的签名算法：" + alg);
            }
            String jwksUri = text(metadata, "jwks_uri");
            if (jwksUri.isBlank() && config.get("jwksUri") != null) {
                jwksUri = String.valueOf(config.get("jwksUri"));
            }
            if (jwksUri.isBlank()) {
                throw new UnauthenticatedException("OIDC 未提供 jwks_uri，无法校验 id_token");
            }
            JsonNode jwks = getJson(URI.create(jwksUri), Map.of("Accept", "application/json"));
            String kid = text(header, "kid");
            PublicKey publicKey = selectJwksKey(jwks, kid);
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(publicKey);
            verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(signatureBytes)) {
                throw new UnauthenticatedException("OIDC id_token 签名校验失败");
            }
        } catch (UnauthenticatedException e) {
            throw e;
        } catch (Exception e) {
            throw new UnauthenticatedException("OIDC id_token 解析或验签失败：" + e.getClass().getSimpleName());
        }
        String expectedIssuer = cfgStr(config, "issuer").replaceAll("/+$", "");
        String tokenIssuer = text(payload, "iss").replaceAll("/+$", "");
        if (!expectedIssuer.isBlank() && !tokenIssuer.isBlank() && !expectedIssuer.equals(tokenIssuer)) {
            throw new UnauthenticatedException("OIDC id_token issuer 不匹配");
        }
        String clientId = cfgStr(config, "clientId");
        if (!clientId.isBlank() && !audienceContains(payload.path("aud"), clientId)) {
            throw new UnauthenticatedException("OIDC id_token audience 不匹配");
        }
        long now = Instant.now().getEpochSecond();
        if (payload.has("exp") && payload.path("exp").asLong() + 60 < now) {
            throw new UnauthenticatedException("OIDC id_token 已过期");
        }
        if (payload.has("nbf") && payload.path("nbf").asLong() - 60 > now) {
            throw new UnauthenticatedException("OIDC id_token 尚未生效");
        }
        return payload;
    }

    private static boolean audienceContains(JsonNode aud, String clientId) {
        if (aud == null || aud.isMissingNode() || aud.isNull()) {
            return false;
        }
        if (aud.isTextual()) {
            return clientId.equals(aud.asText());
        }
        if (aud.isArray()) {
            for (JsonNode item : aud) {
                if (clientId.equals(item.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static PublicKey selectJwksKey(JsonNode jwks, String kid) {
        JsonNode keys = jwks == null ? null : jwks.path("keys");
        if (keys == null || !keys.isArray() || keys.isEmpty()) {
            throw new UnauthenticatedException("OIDC JWKS 未返回可用公钥");
        }
        JsonNode selected = null;
        for (JsonNode key : keys) {
            String keyType = text(key, "kty");
            if (!"RSA".equals(keyType)) {
                continue;
            }
            if (kid != null && !kid.isBlank()) {
                if (kid.equals(text(key, "kid"))) {
                    selected = key;
                    break;
                }
            } else if (selected == null) {
                selected = key;
            }
        }
        if (selected == null) {
            throw new UnauthenticatedException("OIDC JWKS 中未找到匹配的签名公钥");
        }
        try {
            BigInteger modulus = new BigInteger(1, Base64.getUrlDecoder().decode(text(selected, "n")));
            BigInteger exponent = new BigInteger(1, Base64.getUrlDecoder().decode(text(selected, "e")));
            return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(modulus, exponent));
        } catch (Exception e) {
            throw new UnauthenticatedException("OIDC JWKS 公钥解析失败");
        }
    }

    private Claims fetchWeComClaims(Map<String, Object> config, String secret, String code) {
        String corpId = cfgStr(config, "corpId");
        String apiBase = cfgStr(config, "apiBase");
        if (apiBase.isBlank()) {
            apiBase = "https://qyapi.weixin.qq.com";
        }
        apiBase = apiBase.replaceAll("/+$", "");
        if (secret == null || secret.isBlank()) {
            throw new UnauthenticatedException("企业微信登录未配置应用 Secret");
        }
        JsonNode token = getJson(URI.create(apiBase + "/cgi-bin/gettoken?corpid=" + enc(corpId)
                + "&corpsecret=" + enc(secret)), Map.of("Accept", "application/json"));
        ensureWeComSuccess(token, "获取企业微信 access_token 失败");
        String accessToken = text(token, "access_token");
        if (accessToken.isBlank()) {
            throw new UnauthenticatedException("获取企业微信 access_token 失败");
        }
        JsonNode info = getJson(URI.create(apiBase + "/cgi-bin/auth/getuserinfo?access_token=" + enc(accessToken)
                + "&code=" + enc(code)), Map.of("Accept", "application/json"));
        ensureWeComSuccess(info, "企业微信用户信息换取失败");
        String subject = firstNonBlank(text(info, "userid"), text(info, "UserId"), text(info, "openid"));
        if (subject.isBlank()) {
            throw new UnauthenticatedException("企业微信未返回用户标识，请确认成员在该应用可见范围内");
        }
        String displayName = null;
        String email = null;
        try {
            JsonNode user = getJson(URI.create(apiBase + "/cgi-bin/user/get?access_token=" + enc(accessToken)
                    + "&userid=" + enc(subject)), Map.of("Accept", "application/json"));
            if (user.path("errcode").asInt(0) == 0) {
                displayName = trimToNull(text(user, "name"));
                email = trimToNull(firstNonBlank(text(user, "email"), text(user, "biz_mail")));
            }
        } catch (RuntimeException ignored) {
            // 用户详情仅用于展示名与邮箱，失败不阻塞登录
        }
        enforceAllowedDomains(config, email);
        return new Claims(corpId, subject, email, displayName == null ? subject : displayName, subject);
    }

    private JsonNode oidcMetadata(Map<String, Object> config) {
        String issuer = cfgStr(config, "issuer");
        String url = issuer.endsWith("/.well-known/openid-configuration")
                ? issuer : issuer.replaceAll("/+$", "") + "/.well-known/openid-configuration";
        long now = System.currentTimeMillis();
        CachedMetadata cached = metadataCache.get(url);
        if (cached != null && cached.expiresAt() > now) {
            return cached.node();
        }
        JsonNode node = getJson(URI.create(url), Map.of("Accept", "application/json"));
        if (metadataCache.size() >= METADATA_CACHE_MAX) {
            metadataCache.clear();
        }
        metadataCache.put(url, new CachedMetadata(node, now + METADATA_CACHE_TTL_MS));
        return node;
    }

    private SessionLogin loginOrProvision(SsoProviderRow provider, Map<String, Object> config, Claims claims,
            String ip, String userAgent) {
        ResolvedMember resolved = resolveOrCreateMember(provider.workspaceId, provider.kind, claims.issuer(),
                claims.subject(), claims.email(), claims.displayName(), claims.usernameHint(),
                autoProvision(config));
        return accountService.issueSession(resolved.user(), resolved.membership(), ip, userAgent);
    }

    @Override
    public io.github.xiaou61.plugento.account.api.UserView ensureExternalUser(long workspaceId,
            String providerKind, String issuer, String subject, String email, String displayName,
            String usernameHint, boolean autoProvision) {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("外部用户标识不能为空");
        }
        ResolvedMember resolved = resolveOrCreateMember(workspaceId, providerKind, issuer, subject, email,
                displayName, usernameHint, autoProvision);
        UserRow user = resolved.user();
        MembershipRow membership = resolved.membership();
        return new io.github.xiaou61.plugento.account.api.UserView(
                user.id, user.username, user.displayName, membership.role, membership.workspaceId);
    }

    @Override
    public ExternalIdentityResolver.ResolvedUser resolve(long workspaceId, String providerKind, String issuer,
            String subject, String email, String displayName, String usernameHint, boolean autoProvision) {
        ResolvedMember resolved = resolveOrCreateMember(workspaceId, providerKind, issuer, subject, email,
                displayName, usernameHint, autoProvision);
        UserRow user = resolved.user();
        return new ExternalIdentityResolver.ResolvedUser(user.id, user.username, user.displayName,
                resolved.membership().role, workspaceId);
    }

    @Override
    public WeComCredentialProvider.Credentials wecomCredentials(long providerId, long workspaceId) {
        SsoProviderRow row = providerMapper.find(providerId, workspaceId)
                .orElseThrow(() -> new NotFoundException("企业微信身份提供方不存在：" + providerId));
        if (!"wecom".equals(row.kind)) {
            throw new IllegalArgumentException("所选身份提供方不是企业微信类型");
        }
        if (row.enabled == null || !row.enabled) {
            throw new IllegalStateException("企业微信身份提供方已停用");
        }
        Map<String, Object> config = configOf(row);
        String apiBase = cfgStr(config, "apiBase");
        if (apiBase.isBlank()) {
            apiBase = "https://qyapi.weixin.qq.com";
        }
        String secret = decryptSecret(row);
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("企业微信身份提供方未配置应用 Secret");
        }
        return new WeComCredentialProvider.Credentials(cfgStr(config, "corpId"), cfgStr(config, "agentId"),
                apiBase.replaceAll("/+$", ""), secret, autoProvision(config));
    }

    private record ResolvedMember(UserRow user, MembershipRow membership) {}

    private ResolvedMember resolveOrCreateMember(long workspaceId, String providerKind, String issuer,
            String subject, String email, String displayName, String usernameHint, boolean autoProvision) {
        Instant now = Instant.now();
        ExternalIdentityRow identity = identityMapper.find(providerKind, issuer, subject).orElse(null);
        if (identity != null) {
            UserRow user = userMapper.findById(identity.userId)
                    .orElseThrow(() -> new UnauthenticatedException("关联的本地账号不存在"));
            if (!"ACTIVE".equals(user.status)) {
                throw new UnauthenticatedException("账号不可用");
            }
            MembershipRow membership = membershipMapper.findByUserAndWorkspace(user.id, workspaceId)
                    .orElseThrow(() -> new UnauthenticatedException("账号未加入当前工作区"));
            identityMapper.updateLogin(identity.id,
                    email != null ? email : identity.email,
                    displayName != null ? displayName : identity.displayName, now);
            return new ResolvedMember(user, membership);
        }
        if (!autoProvision) {
            throw new UnauthenticatedException("该企业账号尚未开通工作区成员，请联系管理员");
        }
        Claims claims = new Claims(issuer, subject, email == null ? "" : email,
                displayName == null || displayName.isBlank() ? subject : displayName,
                usernameHint == null ? "" : usernameHint);
        String username = uniqueUsername(providerKind, claims);
        UserRow user = new UserRow();
        user.username = username;
        user.passwordHash = passwordEncoder.encode(randomToken(32));
        user.displayName = truncate(claims.displayName() == null || claims.displayName().isBlank()
                ? username : claims.displayName(), 100);
        user.status = "ACTIVE";
        user.createdAt = now;
        user.updatedAt = now;
        userMapper.insert(user);

        MembershipRow membership = new MembershipRow();
        membership.workspaceId = workspaceId;
        membership.userId = user.id;
        membership.role = "MEMBER";
        membership.createdAt = now;
        membershipMapper.insert(membership);

        ExternalIdentityRow created = new ExternalIdentityRow();
        created.providerKind = providerKind;
        created.issuer = issuer;
        created.subject = subject;
        created.userId = user.id;
        created.email = truncate(email, 255);
        created.displayName = truncate(claims.displayName(), 255);
        created.createdAt = now;
        created.lastLoginAt = now;
        identityMapper.insert(created);
        return new ResolvedMember(user, membership);
    }

    private String uniqueUsername(String kind, Claims claims) {
        String base = sanitizeUsername(claims.usernameHint());
        if (base.isBlank()) {
            base = "sso_" + kind + "_" + Digests.sha256Hex(claims.subject()).substring(0, 8);
        }
        String candidate = base;
        int suffix = 1;
        while (userMapper.findByUsername(candidate).isPresent()) {
            suffix++;
            String tail = "_" + suffix;
            candidate = (base.length() + tail.length() > 64 ? base.substring(0, 64 - tail.length()) : base) + tail;
        }
        return candidate;
    }

    // ---------- HTTP / config helpers ----------

    private static JsonNode getJson(URI uri, Map<String, String> headers) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(HTTP_TIMEOUT).GET();
            headers.forEach(builder::header);
            HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new UnauthenticatedException("身份提供方响应异常：HTTP " + response.statusCode());
            }
            return Json.mapper().readTree(response.body());
        } catch (UnauthenticatedException e) {
            throw e;
        } catch (Exception e) {
            throw new UnauthenticatedException("无法连接身份提供方：" + e.getClass().getSimpleName());
        }
    }

    private static JsonNode postForm(URI uri, Map<String, String> form) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(HTTP_TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(formEncode(form)))
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new UnauthenticatedException("身份提供方令牌接口异常：HTTP " + response.statusCode());
            }
            return Json.mapper().readTree(response.body());
        } catch (UnauthenticatedException e) {
            throw e;
        } catch (Exception e) {
            throw new UnauthenticatedException("身份提供方令牌接口不可用：" + e.getClass().getSimpleName());
        }
    }

    private static void ensureWeComSuccess(JsonNode node, String message) {
        int errcode = node.path("errcode").asInt(0);
        if (errcode != 0) {
            throw new UnauthenticatedException(message + "（errcode=" + errcode + "）");
        }
    }

    private SsoProviderRow enabledByKey(String key) {
        SsoProviderRow row = providerMapper.findByKey(key)
                .orElseThrow(() -> new UnauthenticatedException("身份提供方不存在或已停用"));
        if (row.enabled == null || !row.enabled) {
            throw new UnauthenticatedException("身份提供方不存在或已停用");
        }
        return row;
    }

    private Map<String, Object> configOf(SsoProviderRow row) {
        try {
            Object raw = Json.mapper().readValue(row.configJson == null ? "{}" : row.configJson, Object.class);
            if (raw instanceof Map<?, ?> map) {
                Map<String, Object> out = new LinkedHashMap<>();
                map.forEach((k, v) -> out.put(String.valueOf(k), v));
                return out;
            }
        } catch (Exception ignored) {
            // 配置损坏时按空配置处理
        }
        return Map.of();
    }

    private String decryptSecret(SsoProviderRow row) {
        if (row.secretEnc == null || row.secretEnc.isBlank()) {
            return null;
        }
        return secretCipher.decrypt(row.secretEnc);
    }

    private ProviderView toView(SsoProviderRow row) {
        Map<String, Object> config = configOf(row);
        return new ProviderView(row.id, row.providerKey, row.kind, row.name,
                row.enabled == null || row.enabled, config,
                row.secretEnc != null && !row.secretEnc.isBlank(), row.createdAt, row.updatedAt);
    }

    private static Map<String, Object> snapshot(SsoProviderRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", row.providerKey);
        out.put("kind", row.kind);
        out.put("name", row.name);
        out.put("enabled", row.enabled);
        out.put("config", row.configJson);
        out.put("hasSecret", row.secretEnc != null && !row.secretEnc.isBlank());
        return out;
    }

    private static Map<String, Object> validateConfig(String kind, Map<String, Object> input) {
        Map<String, Object> raw = input == null ? Map.of() : input;
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> allowed = "wecom".equals(kind)
                ? List.of("corpId", "agentId", "apiBase", "authorizeEndpoint", "allowedDomains", "autoProvision")
                : List.of("issuer", "clientId", "scopes", "subjectClaim", "emailClaim", "nameClaim",
                        "usernameClaim", "allowedDomains", "autoProvision", "jwksUri");
        for (String key : allowed) {
            Object value = raw.get(key);
            if (value != null) {
                out.put(key, value);
            }
        }
        if ("wecom".equals(kind)) {
            out.put("corpId", requireText(cfgStr(out, "corpId"), "config.corpId", 100));
            out.put("agentId", requireText(cfgStr(out, "agentId"), "config.agentId", 64));
            String apiBase = cfgStr(out, "apiBase");
            out.put("apiBase", apiBase.isBlank() ? "https://qyapi.weixin.qq.com" : requireHttpUrl(apiBase, "config.apiBase"));
            String authorizeEndpoint = cfgStr(out, "authorizeEndpoint");
            if (!authorizeEndpoint.isBlank()) {
                out.put("authorizeEndpoint", requireHttpUrl(authorizeEndpoint, "config.authorizeEndpoint"));
            }
        } else {
            String issuer = requireHttpUrl(cfgStr(out, "issuer"), "config.issuer");
            out.put("issuer", issuer.replaceAll("/+$", ""));
            out.put("clientId", requireText(cfgStr(out, "clientId"), "config.clientId", 200));
            String scopes = cfgStr(out, "scopes");
            out.put("scopes", scopes.isBlank() ? "openid profile email" : scopes.trim());
        }
        if (out.containsKey("autoProvision")) {
            Object v = out.get("autoProvision");
            boolean enabled = v instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(v));
            out.put("autoProvision", enabled);
        }
        if (out.containsKey("allowedDomains")) {
            out.put("allowedDomains", normalizeAllowedDomains(out.get("allowedDomains")));
        }
        return out;
    }

    private static String normalizeAllowedDomains(Object value) {
        List<String> domains = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    domains.add(String.valueOf(item).trim().toLowerCase(Locale.ROOT));
                }
            }
        } else if (value != null) {
            for (String part : String.valueOf(value).split(",")) {
                if (!part.isBlank()) {
                    domains.add(part.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        return String.join(",", domains);
    }

    private static void enforceAllowedDomains(Map<String, Object> config, String email) {
        String allowed = cfgStr(config, "allowedDomains");
        if (allowed.isBlank()) {
            return;
        }
        if (email == null || !email.contains("@")) {
            throw new UnauthenticatedException("该账号缺少企业邮箱，无法校验登录域名");
        }
        String domain = email.substring(email.indexOf('@') + 1).toLowerCase(Locale.ROOT);
        for (String part : allowed.split(",")) {
            if (domain.equals(part.trim())) {
                return;
            }
        }
        throw new UnauthenticatedException("邮箱域名不在允许范围内：" + domain);
    }

    private static boolean autoProvision(Map<String, Object> config) {
        Object value = config.get("autoProvision");
        if (value == null) {
            return true;
        }
        return value instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(value));
    }

    private static String claimName(Map<String, Object> config, String key, String fallback) {
        String value = cfgStr(config, key);
        return value.isBlank() ? fallback : value;
    }

    private static String claim(JsonNode node, String path) {
        JsonNode current = node;
        for (String part : path.split("\\.")) {
            if (current == null) {
                return "";
            }
            current = current.get(part);
        }
        return current == null || current.isNull() ? "" : current.asText("");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText("");
    }

    private static String cfgStr(Map<String, Object> config, String key) {
        Object value = config.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " 长度不能超过 " + maxLength);
        }
        return trimmed;
    }

    private static String requireHttpUrl(String value, String field) {
        String trimmed = requireText(value, field, 500);
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw new IllegalArgumentException(field + " 必须是 http(s) 地址");
        }
        return trimmed;
    }

    private static String normalizeKind(String kind) {
        String value = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if (!KINDS.contains(value)) {
            throw new IllegalArgumentException("kind 仅支持 oidc 或 wecom");
        }
        return value;
    }

    private static String safeReturnTo(String returnTo) {
        if (returnTo == null) {
            return "/";
        }
        String value = returnTo.trim();
        if (!value.startsWith("/") || value.startsWith("//") || value.indexOf('\\') >= 0
                || value.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f)) {
            return "/";
        }
        String truncated = truncate(value, 255);
        try {
            java.net.URI.create(truncated);
        } catch (IllegalArgumentException e) {
            return "/";
        }
        return truncated;
    }

    private static String appendQuery(String base, Map<String, String> params) {
        StringBuilder sb = new StringBuilder(base);
        sb.append(base.contains("?") ? '&' : '?');
        boolean first = true;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!first) {
                sb.append('&');
            }
            first = false;
            sb.append(enc(entry.getKey())).append('=').append(enc(entry.getValue()));
        }
        return sb.toString();
    }

    private static String formEncode(Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> entry : form.entrySet()) {
            if (!first) {
                sb.append('&');
            }
            first = false;
            sb.append(enc(entry.getKey())).append('=').append(enc(entry.getValue()));
        }
        return sb.toString();
    }

    private static String enc(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String randomToken(int bytes) {
        byte[] raw = new byte[bytes];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static String pkceChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException("无法计算 PKCE challenge", e);
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String sanitizeUsername(String hint) {
        if (hint == null) {
            return "";
        }
        String cleaned = hint.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "");
        if (cleaned.length() > 32) {
            cleaned = cleaned.substring(0, 32);
        }
        return cleaned;
    }
}
