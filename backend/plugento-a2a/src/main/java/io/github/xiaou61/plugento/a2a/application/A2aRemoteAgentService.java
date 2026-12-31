package io.github.xiaou61.plugento.a2a.application;

import io.github.xiaou61.plugento.a2a.persistence.A2aRemoteAgentMapper;
import io.github.xiaou61.plugento.a2a.persistence.A2aRemoteAgentRow;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * 远程 A2A Agent 登记服务（入站，ADR-0099）：拉取并校验 Agent Card（可选验证 JWS 签名）、
 * 选择 HTTP+JSON 1.0 接口、加密保存凭据（SecretBox / SecretCipher），提供调用时的认证头与启用校验。
 */
@Service
public class A2aRemoteAgentService {

    private static final Pattern HEADER_NAME = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
    private static final String TRUST_VERIFIED = "verified";
    private static final String TRUST_COMMUNITY = "community";
    private static final String AUTH_NONE = "NONE";
    private static final String AUTH_BEARER = "BEARER";
    private static final String AUTH_HEADER = "HEADER";

    private record FetchedCard(A2aCardParser.ParsedCard card, boolean cardSigned, boolean signatureVerified) {}

    private final A2aRemoteAgentMapper mapper;
    private final A2aHttpClient httpClient;
    private final SecretCipher secretCipher;

    public A2aRemoteAgentService(A2aRemoteAgentMapper mapper, A2aHttpClient httpClient, SecretCipher secretCipher) {
        this.mapper = mapper;
        this.httpClient = httpClient;
        this.secretCipher = secretCipher;
    }

    public PageResult<A2aApi.RemoteAgentView> list(long workspaceId, PageQuery query) {
        List<A2aApi.RemoteAgentView> items = mapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
        return PageResult.slice(items, query);
    }

    public A2aApi.RemoteAgentView create(long workspaceId, long actorId, A2aApi.RemoteAgentInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String trustLevel = normalizeTrust(input.trustLevel());
        String authType = normalizeAuthType(input.authType());
        String headerName = normalizeHeaderName(authType, input.authHeaderName());
        String token = Utils.trimToNull(input.authToken());
        if (!AUTH_NONE.equals(authType) && token == null) {
            throw new IllegalArgumentException("启用认证时必须填写凭据");
        }
        if (token != null && token.length() > 4000) {
            throw new IllegalArgumentException("凭据过长（最多 4000 字符）");
        }
        String cardUrl = httpClient.validateUrl(input.agentCardUrl(), "Agent Card URL");
        FetchedCard fetched = fetchCard(cardUrl, authType, headerName, token);
        String name = Utils.trimToNull(input.name());
        if (name == null) {
            name = fetched.card().name();
        }
        name = Utils.requireText(name, "名称", 200);
        Instant now = Instant.now();
        A2aRemoteAgentRow row = new A2aRemoteAgentRow();
        row.workspaceId = workspaceId;
        row.name = name;
        row.description = fetched.card().description();
        row.agentCardUrl = cardUrl;
        row.endpointUrl = fetched.card().endpointUrl();
        row.protocolBinding = fetched.card().protocolBinding();
        row.protocolVersion = fetched.card().protocolVersion();
        row.tenant = fetched.card().tenant();
        row.trustLevel = trustLevel;
        row.authType = authType;
        row.authHeaderName = headerName;
        row.authSecretEnc = token == null ? null : secretCipher.encrypt(token);
        row.cardJson = fetched.card().rawCardJson();
        row.cardSigned = fetched.cardSigned();
        row.signatureVerified = fetched.signatureVerified();
        row.enabled = input.enabled() == null || input.enabled();
        row.lastCheckedAt = now;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        mapper.insert(row);
        return toView(row);
    }

    public A2aApi.RemoteAgentView update(long workspaceId, long id, A2aApi.RemoteAgentInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        A2aRemoteAgentRow row = require(workspaceId, id);
        if (input.name() != null && !input.name().isBlank()) {
            row.name = Utils.requireText(input.name(), "名称", 200);
        }
        if (input.trustLevel() != null && !input.trustLevel().isBlank()) {
            row.trustLevel = normalizeTrust(input.trustLevel());
        }
        String authType = input.authType() == null || input.authType().isBlank()
                ? row.authType : normalizeAuthType(input.authType());
        String token = Utils.trimToNull(input.authToken());
        if (token != null && token.length() > 4000) {
            throw new IllegalArgumentException("凭据过长（最多 4000 字符）");
        }
        if (AUTH_NONE.equals(authType)) {
            row.authType = AUTH_NONE;
            row.authHeaderName = null;
            row.authSecretEnc = null;
        } else {
            String headerName = input.authHeaderName() != null && !input.authHeaderName().isBlank()
                    ? normalizeHeaderName(authType, input.authHeaderName())
                    : normalizeHeaderName(authType, row.authHeaderName);
            if (token != null) {
                row.authSecretEnc = secretCipher.encrypt(token);
            } else if (row.authSecretEnc == null || row.authSecretEnc.isBlank()) {
                throw new IllegalArgumentException("启用认证时必须填写凭据");
            }
            row.authType = authType;
            row.authHeaderName = headerName;
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        boolean cardUrlChanged = false;
        if (input.agentCardUrl() != null && !input.agentCardUrl().isBlank()) {
            String cardUrl = httpClient.validateUrl(input.agentCardUrl(), "Agent Card URL");
            cardUrlChanged = !cardUrl.equals(row.agentCardUrl);
        }
        Instant now = Instant.now();
        if (cardUrlChanged) {
            applyFetchedCard(row, httpClient.validateUrl(input.agentCardUrl(), "Agent Card URL"), now);
        }
        row.updatedAt = now;
        mapper.update(row);
        return toView(row);
    }

    public void delete(long workspaceId, long id) {
        A2aRemoteAgentRow row = require(workspaceId, id);
        mapper.delete(row.id, workspaceId);
    }

    public A2aApi.RemoteAgentView refresh(long workspaceId, long id) {
        A2aRemoteAgentRow row = require(workspaceId, id);
        Instant now = Instant.now();
        try {
            applyFetchedCard(row, row.agentCardUrl, now);
            row.lastError = null;
            row.updatedAt = now;
            mapper.update(row);
            return toView(row);
        } catch (RuntimeException e) {
            row.lastError = Utils.truncate(Utils.errorMessage(e, 500), 500);
            row.lastCheckedAt = now;
            row.updatedAt = now;
            mapper.update(row);
            throw new IllegalArgumentException(row.lastError);
        }
    }

    public A2aRemoteAgentRow require(long workspaceId, long id) {
        return mapper.find(id, workspaceId).orElseThrow(() -> new NotFoundException("远程 A2A Agent 不存在：" + id));
    }

    /** 供工作流保存/执行校验：远程 Agent 存在且启用，否则 IllegalArgumentException。 */
    public A2aRemoteAgentRow requireEnabled(long workspaceId, long remoteAgentId, String prefix) {
        String label = prefix == null || prefix.isBlank() ? "" : prefix;
        A2aRemoteAgentRow row;
        try {
            row = require(workspaceId, remoteAgentId);
        } catch (NotFoundException e) {
            throw new IllegalArgumentException(label + "远程 A2A Agent 不存在：" + remoteAgentId);
        }
        if (row.enabled != null && !row.enabled) {
            throw new IllegalArgumentException(label + "远程 A2A Agent 已停用：" + remoteAgentId);
        }
        return row;
    }

    /** 调用远程 Agent 时的鉴权请求头（解密凭据；未配置认证返回空 Map）。 */
    public Map<String, String> authHeaders(A2aRemoteAgentRow row) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (row == null || row.authType == null || AUTH_NONE.equals(row.authType)
                || row.authSecretEnc == null || row.authSecretEnc.isBlank()) {
            return headers;
        }
        String secret = secretCipher.decrypt(row.authSecretEnc);
        if (AUTH_BEARER.equals(row.authType)) {
            headers.put("Authorization", "Bearer " + secret);
        } else if (AUTH_HEADER.equals(row.authType) && row.authHeaderName != null) {
            headers.put(row.authHeaderName, secret);
        }
        return headers;
    }

    public void recordLastError(long workspaceId, long id, String error) {
        try {
            A2aRemoteAgentRow row = mapper.find(id, workspaceId).orElse(null);
            if (row == null) {
                return;
            }
            row.lastError = Utils.truncate(error, 500);
            row.lastCheckedAt = Instant.now();
            mapper.update(row);
        } catch (RuntimeException ignored) {
            // 错误回写失败不影响主流程
        }
    }

    private void applyFetchedCard(A2aRemoteAgentRow row, String cardUrl, Instant now) {
        FetchedCard fetched = fetchCard(cardUrl, row.authType, row.authHeaderName, decryptQuietly(row));
        row.agentCardUrl = cardUrl;
        row.description = fetched.card().description();
        row.endpointUrl = fetched.card().endpointUrl();
        row.protocolBinding = fetched.card().protocolBinding();
        row.protocolVersion = fetched.card().protocolVersion();
        row.tenant = fetched.card().tenant();
        row.cardJson = fetched.card().rawCardJson();
        row.cardSigned = fetched.cardSigned();
        row.signatureVerified = fetched.signatureVerified();
        row.lastCheckedAt = now;
        if (row.name == null || row.name.isBlank()) {
            row.name = fetched.card().name();
        }
    }

    private String decryptQuietly(A2aRemoteAgentRow row) {
        if (row.authSecretEnc == null || row.authSecretEnc.isBlank()) {
            return null;
        }
        try {
            return secretCipher.decrypt(row.authSecretEnc);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private FetchedCard fetchCard(String cardUrl, String authType, String authHeaderName, String token) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (token != null && !token.isBlank()) {
            if (AUTH_HEADER.equals(authType) && authHeaderName != null
                    && HEADER_NAME.matcher(authHeaderName).matches()) {
                headers.put(authHeaderName, token);
            } else if (AUTH_BEARER.equals(authType)) {
                headers.put("Authorization", "Bearer " + token);
            }
        }
        A2aHttpClient.HttpResult response = httpClient.get(cardUrl, "Agent Card", headers);
        if (response.status() < 200 || response.status() >= 300) {
            throw new IllegalArgumentException("拉取 Agent Card 失败：HTTP " + response.status());
        }
        Object parsed;
        try {
            parsed = Utils.jsonMapper().readValue(response.body(), Object.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("远程 Agent Card 不是合法 JSON");
        }
        Map<String, Object> card = A2aJson.map(parsed);
        if (card == null) {
            throw new IllegalArgumentException("远程 Agent Card 不是 JSON 对象");
        }
        boolean cardSigned = card.get("signatures") instanceof List<?> list && !list.isEmpty();
        boolean signatureVerified = false;
        if (cardSigned) {
            A2aCardSignatureService.verifyOrThrow(card, jku -> {
                String url = httpClient.validateUrl(jku, "Agent Card JWKS URL");
                A2aHttpClient.HttpResult jwks = httpClient.get(url, "Agent Card JWKS", null);
                if (jwks.status() < 200 || jwks.status() >= 300) {
                    throw new IllegalArgumentException("拉取 Agent Card JWKS 失败：HTTP " + jwks.status());
                }
                return jwks.body();
            });
            signatureVerified = true;
        }
        A2aCardParser.ParsedCard parsedCard = A2aCardParser.parse(card, response.body());
        httpClient.validateUrl(parsedCard.endpointUrl(), "远程 A2A 接口地址");
        return new FetchedCard(parsedCard, cardSigned, signatureVerified);
    }

    private static String normalizeTrust(String trustLevel) {
        String value = trustLevel == null || trustLevel.isBlank()
                ? TRUST_COMMUNITY : trustLevel.trim().toLowerCase(Locale.ROOT);
        if (!TRUST_VERIFIED.equals(value) && !TRUST_COMMUNITY.equals(value)) {
            throw new IllegalArgumentException("信任等级仅支持 verified 或 community");
        }
        return value;
    }

    private static String normalizeAuthType(String authType) {
        String value = authType == null || authType.isBlank() ? AUTH_NONE : authType.trim().toUpperCase(Locale.ROOT);
        if (!AUTH_NONE.equals(value) && !AUTH_BEARER.equals(value) && !AUTH_HEADER.equals(value)) {
            throw new IllegalArgumentException("认证类型仅支持 NONE、BEARER 或 HEADER");
        }
        return value;
    }

    private static String normalizeHeaderName(String authType, String headerName) {
        if (!AUTH_HEADER.equals(authType)) {
            return null;
        }
        String value = headerName == null ? "" : headerName.trim();
        if (!HEADER_NAME.matcher(value).matches()) {
            throw new IllegalArgumentException("自定义认证头名不合法（仅字母数字与连字符，最多 64 字符）");
        }
        if ("Content-Type".equalsIgnoreCase(value) || "Accept".equalsIgnoreCase(value)
                || "A2A-Version".equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("自定义认证头名不能使用协议保留头：" + value);
        }
        return value;
    }

    private A2aApi.RemoteAgentView toView(A2aRemoteAgentRow row) {
        return new A2aApi.RemoteAgentView(row.id, row.name, row.description == null ? "" : row.description,
                row.agentCardUrl, row.endpointUrl, row.protocolBinding, row.protocolVersion, row.tenant,
                row.trustLevel, row.authType, row.authHeaderName,
                row.authSecretEnc != null && !row.authSecretEnc.isBlank(),
                row.enabled == null || row.enabled, Boolean.TRUE.equals(row.cardSigned),
                Boolean.TRUE.equals(row.signatureVerified), skillsOf(row.cardJson), row.lastError,
                row.lastCheckedAt, row.createdAt, row.updatedAt);
    }

    private static List<A2aApi.SkillView> skillsOf(String cardJson) {
        if (cardJson == null || cardJson.isBlank()) {
            return List.of();
        }
        try {
            Map<String, Object> card = A2aJson.map(Utils.jsonMapper().readValue(cardJson, Object.class));
            if (card == null) {
                return List.of();
            }
            A2aCardParser.ParsedCard parsed = A2aCardParser.parse(card, cardJson);
            return parsed.skills();
        } catch (RuntimeException e) {
            return List.of();
        }
    }
}
