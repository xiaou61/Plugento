package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.common.RateLimitExceededException;
import io.github.xiaou61.plugento.kernel.api.security.OutboundUrlPolicy;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * MCP Registry / Server Card 发现服务（ADR-0102，只读 BFF）：
 * 查询官方 MCP Registry（{@code GET {baseUrl}/v0/servers}），归一化为管理端发现页条目；
 * 外部内容一律视为不可信输入（仅解析展示与预填，不自动登记），并带 SSRF 校验、超时、
 * 每用户限流、短缓存与失败降级（陈旧缓存/熔断/不可用提示）。同时生成 Plugento 知识库 MCP 端点的 Server Card。
 */
@Service
public class McpRegistryService {

    private static final Logger log = LoggerFactory.getLogger(McpRegistryService.class);

    static final String SOURCE_REGISTRY = "official-registry";
    static final String SOURCE_LOCAL = "server-card";
    static final String TRUST_OFFICIAL = "official";
    static final String TRUST_COMMUNITY = "community";
    private static final String REGISTRY_SERVERS_PATH = "/v0/servers";
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_QUERY_LENGTH = 100;
    private static final int MAX_CURSOR_LENGTH = 200;
    private static final int MAX_CACHE_ENTRIES = 200;
    private static final long STALE_MAX_MS = 30 * 60_000L;
    private static final int CIRCUIT_FAILURE_THRESHOLD = 3;
    private static final long CIRCUIT_COOLDOWN_MS = 30_000L;
    private static final Pattern REF_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");
    private static final Set<String> OFFICIAL_NAMESPACES = Set.of(
            "io.modelcontextprotocol", "com.modelcontextprotocol",
            "io.github.modelcontextprotocol", "com.github.modelcontextprotocol",
            "io.github.github", "com.github.github");

    /** 归一化后的 Registry 条目（只读展示与预填 MCP 网关登记表单用）。 */
    public record RegistryServer(
            String registryId,
            String name,
            String description,
            String version,
            String source,
            String trustLevel,
            boolean verified,
            String transport,
            String url,
            List<String> command,
            List<String> requiredConfig,
            List<String> secretConfig,
            String repositoryUrl,
            String homepageUrl,
            String prefillRef,
            String updatedAt) {}

    /** 发现查询结果：available=false 表示外部不可用（降级提示）；stale=true 表示返回的是陈旧缓存。 */
    public record RegistrySearchResult(
            List<RegistryServer> items,
            boolean available,
            boolean degraded,
            boolean stale,
            String nextCursor,
            String message,
            String source) {}

    private record CacheEntry(RegistrySearchResult result, long storedAt) {}

    private final McpRegistryProperties properties;
    private final HttpClient http;
    private final Map<Long, Deque<Long>> rateWindows = new ConcurrentHashMap<>();
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private final AtomicLong circuitOpenUntil = new AtomicLong();

    @Autowired
    public McpRegistryService(McpRegistryProperties properties) {
        this(properties, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    }

    McpRegistryService(McpRegistryProperties properties, HttpClient http) {
        this.properties = properties;
        this.http = http;
    }

    public RegistrySearchResult search(long userId, String rawQuery, int rawLimit, String rawCursor) {
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new IllegalArgumentException("关键词不能超过 " + MAX_QUERY_LENGTH + " 字符");
        }
        int limit = Math.max(1, Math.min(50, rawLimit <= 0 ? 20 : rawLimit));
        String cursor = rawCursor == null ? "" : rawCursor.trim();
        if (cursor.length() > MAX_CURSOR_LENGTH) {
            throw new IllegalArgumentException("cursor 不合法");
        }
        if (!properties.enabled()) {
            return unavailable("MCP Registry 发现未启用（PLUGENTO_MCP_REGISTRY_ENABLED=false）");
        }
        if (!allowRate(userId)) {
            throw new RateLimitExceededException("MCP Registry 查询过于频繁，请稍后再试");
        }
        String cacheKey = query.toLowerCase(Locale.ROOT) + "|" + limit + "|" + cursor;
        long now = System.currentTimeMillis();
        CacheEntry cached = cache.get(cacheKey);
        long freshMs = properties.cacheSeconds() * 1000L;
        if (cached != null && freshMs > 0 && now - cached.storedAt() < freshMs) {
            return cached.result();
        }
        if (now < circuitOpenUntil.get()) {
            return staleOrUnavailable(cached, now, "官方 MCP Registry 暂时不可用（熔断冷却中）");
        }
        try {
            RegistrySearchResult result = fetch(query, limit, cursor);
            // 始终保留最近成功结果，供上游失败时陈旧降级（新鲜度由 cacheSeconds 控制）
            putCache(cacheKey, new CacheEntry(result, now));
            consecutiveFailures.set(0);
            return result;
        } catch (RuntimeException e) {
            String reason = Utils.errorMessage(e, 120);
            log.warn("mcp registry query failed: {}", reason);
            if (consecutiveFailures.incrementAndGet() >= CIRCUIT_FAILURE_THRESHOLD) {
                circuitOpenUntil.set(now + CIRCUIT_COOLDOWN_MS);
            }
            return staleOrUnavailable(cached, now, "官方 MCP Registry 暂不可用：" + reason);
        }
    }

    private RegistrySearchResult staleOrUnavailable(CacheEntry cached, long now, String reason) {
        if (cached != null && now - cached.storedAt() < STALE_MAX_MS) {
            return new RegistrySearchResult(cached.result().items(), true, true, true,
                    cached.result().nextCursor(), reason + "，展示上次缓存结果", SOURCE_REGISTRY);
        }
        return unavailable(reason + "。可稍后重试，或手动导入 Server Card JSON 预填登记");
    }

    private static RegistrySearchResult unavailable(String message) {
        return new RegistrySearchResult(List.of(), false, true, false, null, message, SOURCE_REGISTRY);
    }

    private RegistrySearchResult fetch(String query, int limit, String cursor) {
        String baseUrl = OutboundUrlPolicy.validate(properties.baseUrl(), properties.allowPrivateHost(),
                "MCP Registry 地址");
        StringBuilder target = new StringBuilder(baseUrl).append(REGISTRY_SERVERS_PATH).append("?limit=").append(limit);
        if (!query.isEmpty()) {
            target.append("&search=").append(URLEncoder.encode(query, StandardCharsets.UTF_8));
        }
        if (!cursor.isEmpty()) {
            target.append("&cursor=").append(URLEncoder.encode(cursor, StandardCharsets.UTF_8));
        }
        String url = OutboundUrlPolicy.validate(target.toString(), properties.allowPrivateHost(),
                "MCP Registry 地址");
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(properties.timeoutMs()))
                .header("Accept", "application/json")
                .header("User-Agent", "plugento-mcp-registry/1.0")
                .GET()
                .build();
        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("请求被中断");
        } catch (IOException e) {
            throw new IllegalStateException("连接失败（" + Utils.errorMessage(e, 80) + "）");
        }
        try (InputStream body = response.body()) {
            byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new IllegalStateException("响应过大");
            }
            if (response.statusCode() != 200) {
                throw new IllegalStateException("上游返回 HTTP " + response.statusCode());
            }
            JsonNode root = Utils.jsonMapper().readTree(bytes);
            List<RegistryServer> items = parseRegistryPayload(root);
            String nextCursor = null;
            JsonNode metadata = root.get("metadata");
            if (metadata != null && metadata.isObject()) {
                String value = metadata.path("nextCursor").asText("");
                if (!value.isBlank()) {
                    nextCursor = value;
                }
            }
            if (nextCursor == null) {
                String value = root.path("nextCursor").asText("");
                if (!value.isBlank()) {
                    nextCursor = value;
                }
            }
            return new RegistrySearchResult(items, true, false, false, nextCursor, null, SOURCE_REGISTRY);
        } catch (IOException e) {
            throw new IllegalStateException("读取响应失败");
        }
    }

    private boolean allowRate(long userId) {
        int limit = properties.rateLimitPerMinute();
        if (limit <= 0) {
            return true;
        }
        long minute = System.currentTimeMillis() / 60_000L;
        Deque<Long> window = rateWindows.computeIfAbsent(userId, id -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < minute) {
                window.pollFirst();
            }
            if (window.size() >= limit) {
                return false;
            }
            window.addLast(minute);
            if (rateWindows.size() > 5000) {
                rateWindows.clear();
            }
            return true;
        }
    }

    private void putCache(String key, CacheEntry entry) {
        if (cache.size() >= MAX_CACHE_ENTRIES && !cache.containsKey(key)) {
            String oldestKey = null;
            long oldest = Long.MAX_VALUE;
            for (Map.Entry<String, CacheEntry> item : cache.entrySet()) {
                if (item.getValue().storedAt() < oldest) {
                    oldest = item.getValue().storedAt();
                    oldestKey = item.getKey();
                }
            }
            if (oldestKey != null) {
                cache.remove(oldestKey);
            }
        }
        cache.put(key, entry);
    }

    // ---------- Registry 载荷解析（外部内容不可信，宽容解析、只读展示） ----------

    /** 解析官方 Registry 返回载荷为归一化条目；字段缺失/类型不符时跳过该条目。 */
    public static List<RegistryServer> parseRegistryPayload(JsonNode root) {
        if (root == null || !root.isObject()) {
            return List.of();
        }
        JsonNode array = firstArray(root, "servers", "items", "data", "results");
        if (array == null) {
            return List.of();
        }
        Map<String, RegistryServer> byId = new LinkedHashMap<>();
        Set<String> explicitNotLatest = new LinkedHashSet<>();
        for (JsonNode wrapper : array) {
            if (wrapper == null || !wrapper.isObject()) {
                continue;
            }
            JsonNode server = wrapper.get("server") != null && wrapper.get("server").isObject()
                    ? wrapper.get("server") : wrapper;
            JsonNode meta = wrapper.get("_meta") != null && wrapper.get("_meta").isObject()
                    ? wrapper.get("_meta") : server.get("_meta");
            RegistryServer parsed = parseEntry(server, meta);
            if (parsed == null) {
                continue;
            }
            Boolean latest = latestFlag(meta);
            if (Boolean.FALSE.equals(latest)) {
                explicitNotLatest.add(parsed.registryId());
                continue;
            }
            byId.putIfAbsent(parsed.registryId(), parsed);
        }
        if (byId.isEmpty()) {
            // 全部被标为旧版本时仍返回（避免空列表误导）
            for (JsonNode wrapper : array) {
                JsonNode server = wrapper.get("server") != null && wrapper.get("server").isObject()
                        ? wrapper.get("server") : wrapper;
                JsonNode meta = wrapper.get("_meta") != null && wrapper.get("_meta").isObject()
                        ? wrapper.get("_meta") : server.get("_meta");
                RegistryServer parsed = parseEntry(server, meta);
                if (parsed != null) {
                    byId.putIfAbsent(parsed.registryId(), parsed);
                }
            }
        }
        return new ArrayList<>(byId.values());
    }

    private static JsonNode firstArray(JsonNode root, String... names) {
        for (String name : names) {
            JsonNode node = root.get(name);
            if (node != null && node.isArray()) {
                return node;
            }
        }
        return null;
    }

    private static RegistryServer parseEntry(JsonNode server, JsonNode meta) {
        String registryId = text(server, "name");
        if (registryId.isBlank()) {
            registryId = text(server, "id");
        }
        if (registryId.isBlank()) {
            return null;
        }
        String title = text(server, "title");
        String displayName = title.isBlank() ? shortName(registryId) : title;
        String description = text(server, "description");
        String version = text(server, "version");
        String repositoryUrl = repositoryUrl(server);
        String homepageUrl = firstText(server, "homepage", "homepageUrl", "websiteUrl", "website");
        String updatedAt = firstText(server, "updatedAt", "updated_at");
        List<String> requiredConfig = new ArrayList<>();
        List<String> secretConfig = new ArrayList<>();
        String url = "";
        String transport = "stdio";
        List<String> command = List.of();

        JsonNode remotes = server.get("remotes");
        if (remotes != null && remotes.isArray()) {
            for (JsonNode remote : remotes) {
                if (remote == null || !remote.isObject()) {
                    continue;
                }
                String remoteUrl = text(remote, "url");
                if (remoteUrl.isBlank()) {
                    continue;
                }
                String type = text(remote, "type").toLowerCase(Locale.ROOT);
                collectDeclaredNames(remote.get("headers"), requiredConfig, secretConfig);
                if (url.isBlank() && (type.isEmpty() || type.contains("http"))) {
                    url = remoteUrl;
                    transport = "http";
                }
            }
        }

        JsonNode packages = server.get("packages");
        if (url.isBlank() && packages != null && packages.isArray()) {
            for (JsonNode pkg : packages) {
                if (pkg == null || !pkg.isObject()) {
                    continue;
                }
                JsonNode transportNode = pkg.get("transport");
                String pkgTransport = transportNode != null && transportNode.isObject()
                        ? text(transportNode, "type") : "";
                String pkgUrl = transportNode != null && transportNode.isObject()
                        ? text(transportNode, "url") : "";
                collectEnvNames(pkg.get("environmentVariables"), requiredConfig, secretConfig);
                collectDeclaredNames(pkg.get("headers"), requiredConfig, secretConfig);
                if (pkgUrl.startsWith("http")) {
                    url = pkgUrl;
                    transport = "http";
                    break;
                }
                String registryType = text(pkg, "registryType").toLowerCase(Locale.ROOT);
                String identifier = text(pkg, "identifier");
                if (identifier.isBlank()) {
                    continue;
                }
                List<String> built = buildStdioCommand(registryType, identifier);
                if (!built.isEmpty()) {
                    command = built;
                    transport = pkgTransport.toLowerCase(Locale.ROOT).contains("http") ? "http" : "stdio";
                    break;
                }
                if (pkgTransport.toLowerCase(Locale.ROOT).contains("http")) {
                    transport = "http";
                }
            }
        }
        boolean verified = isVerified(registryId, server, meta);
        String trustLevel = verified ? TRUST_OFFICIAL : TRUST_COMMUNITY;
        String metaUpdated = metaUpdatedAt(meta);
        if (metaUpdated != null && !metaUpdated.isBlank()) {
            updatedAt = metaUpdated;
        }
        return new RegistryServer(
                Utils.truncate(registryId, 200),
                Utils.truncate(displayName, 200),
                Utils.truncate(description, 2000),
                Utils.truncate(version, 64),
                SOURCE_REGISTRY, trustLevel, verified,
                transport, Utils.truncate(url, 1000), command,
                List.copyOf(new LinkedHashSet<>(requiredConfig)),
                List.copyOf(new LinkedHashSet<>(secretConfig)),
                Utils.truncate(repositoryUrl, 1000),
                Utils.truncate(homepageUrl, 1000),
                prefillRef(registryId), Utils.truncate(updatedAt, 64));
    }

    private static List<String> buildStdioCommand(String registryType, String identifier) {
        String id = identifier.trim();
        return switch (registryType) {
            case "npm" -> List.of("npx", "-y", id);
            case "pypi" -> List.of("uvx", id);
            case "oci", "docker" -> List.of("docker", "run", "-i", "--rm", id);
            default -> List.of();
        };
    }

    private static void collectEnvNames(JsonNode variables, List<String> required, List<String> secret) {
        if (variables == null || !variables.isArray()) {
            return;
        }
        for (JsonNode item : variables) {
            if (item == null || !item.isObject()) {
                continue;
            }
            String name = text(item, "name");
            if (name.isBlank()) {
                continue;
            }
            required.add(name);
            if (item.path("isSecret").asBoolean(false) || item.path("secret").asBoolean(false)) {
                secret.add(name);
            }
        }
    }

    private static void collectDeclaredNames(JsonNode headers, List<String> required, List<String> secret) {
        if (headers == null) {
            return;
        }
        if (headers.isArray()) {
            for (JsonNode item : headers) {
                if (item == null) {
                    continue;
                }
                if (item.isString() || item.isTextual()) {
                    if (!item.asText("").isBlank()) {
                        required.add(item.asText("").trim());
                    }
                } else if (item.isObject()) {
                    String name = firstText(item, "name", "key", "header");
                    if (!name.isBlank()) {
                        required.add(name);
                        if (item.path("isSecret").asBoolean(false) || item.path("secret").asBoolean(false)) {
                            secret.add(name);
                        }
                    }
                }
            }
        } else if (headers.isObject()) {
            for (Map.Entry<String, JsonNode> entry : headers.properties()) {
                if (entry.getKey() == null || entry.getKey().isBlank()) {
                    continue;
                }
                required.add(entry.getKey());
                JsonNode value = entry.getValue();
                if (value != null && value.isObject()
                        && (value.path("isSecret").asBoolean(false) || value.path("secret").asBoolean(false))) {
                    secret.add(entry.getKey());
                }
            }
        }
    }

    static boolean isVerified(String registryId, JsonNode server, JsonNode meta) {
        String namespace = registryId.contains("/")
                ? registryId.substring(0, registryId.indexOf('/')).toLowerCase(Locale.ROOT) : "";
        if (OFFICIAL_NAMESPACES.contains(namespace)) {
            return true;
        }
        if (flagTrue(server, "verified")) {
            return true;
        }
        if (meta != null && meta.isObject()) {
            if (flagTrue(meta, "verified")) {
                return true;
            }
            for (Map.Entry<String, JsonNode> entry : meta.properties()) {
                JsonNode value = entry.getValue();
                if (value != null && value.isObject()) {
                    if (flagTrue(value, "verified")) {
                        return true;
                    }
                    String trust = text(value, "trustLevel").toLowerCase(Locale.ROOT);
                    if (TRUST_OFFICIAL.equals(trust)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static Boolean latestFlag(JsonNode meta) {
        if (meta == null || !meta.isObject()) {
            return null;
        }
        for (Map.Entry<String, JsonNode> entry : meta.properties()) {
            JsonNode value = entry.getValue();
            if (value != null && value.isObject() && value.has("isLatest")) {
                return value.path("isLatest").asBoolean(true);
            }
        }
        return null;
    }

    private static String metaUpdatedAt(JsonNode meta) {
        if (meta == null || !meta.isObject()) {
            return null;
        }
        for (Map.Entry<String, JsonNode> entry : meta.properties()) {
            JsonNode value = entry.getValue();
            if (value != null && value.isObject()) {
                String updated = firstText(value, "updatedAt", "publishedAt");
                if (!updated.isBlank()) {
                    return updated;
                }
            }
        }
        return null;
    }

    private static boolean flagTrue(JsonNode node, String field) {
        if (node == null) {
            return false;
        }
        JsonNode value = node.get(field);
        return value != null && value.asBoolean(false);
    }

    private static String repositoryUrl(JsonNode server) {
        JsonNode repository = server.get("repository");
        if (repository != null) {
            if (repository.isObject()) {
                String url = text(repository, "url");
                if (!url.isBlank()) {
                    return url;
                }
            } else if (repository.isString() || repository.isTextual()) {
                return repository.asText("");
            }
        }
        return firstText(server, "repositoryUrl", "repository_url", "sourceUrl");
    }

    private static String shortName(String registryId) {
        int slash = registryId.lastIndexOf('/');
        return slash >= 0 && slash < registryId.length() - 1 ? registryId.substring(slash + 1) : registryId;
    }

    static String prefillRef(String registryId) {
        String base = shortName(registryId);
        String slug = base.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+", "").replaceAll("-+$", "");
        if (slug.length() > 64) {
            slug = slug.substring(0, 64).replaceAll("-+$", "");
        }
        if (slug.isEmpty() || !REF_PATTERN.matcher(slug).matches()) {
            slug = "registry-server";
        }
        return slug;
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return "";
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.isContainer()) {
            return "";
        }
        return value.asText("").trim();
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (!value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    // ---------- Server Card 生成（Plugento 知识库 MCP 端点对外发现） ----------

    public Map<String, Object> serverCard(String requestBaseUrl) {
        String base = properties.publicBaseUrl().isBlank()
                ? (requestBaseUrl == null ? "" : requestBaseUrl.trim()) : properties.publicBaseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("serverCardVersion", "1.0");
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", "plugento-knowledge");
        info.put("title", "Plugento 企业知识库");
        info.put("version", properties.serverCardVersion());
        card.put("serverInfo", info);
        card.put("description", "Plugento 企业知识库 MCP 端点：按知识库访问令牌范围检索与读取企业知识库文档（混合检索、章节读取、文档读取）");
        card.put("protocolVersion", "2025-06-18");
        Map<String, Object> transport = new LinkedHashMap<>();
        transport.put("type", "streamable-http");
        transport.put("url", base + "/api/v1/mcp");
        card.put("transport", transport);
        Map<String, Object> auth = new LinkedHashMap<>();
        auth.put("type", "bearer");
        auth.put("tokenPrefix", "pkb_");
        auth.put("description", "知识库访问令牌（pkb_ 前缀），在管理端「访问令牌」签发并限定可见知识库与工具范围");
        card.put("authentication", auth);
        card.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("list_knowledge_bases", "列出当前访问令牌可见的知识库（key、名称、说明）"));
        tools.add(tool("knowledge_search", "检索企业知识库中与问题相关的资料片段（按令牌范围限定知识库），返回带编号的来源片段与 chunkId"));
        tools.add(tool("knowledge_fetch", "按 chunkId 读取知识分块原文（含章节上下文与来源链接）"));
        tools.add(tool("read_document", "按 documentId 读取文档摘要、章节目录与分块（可按 section 过滤章节）"));
        card.put("tools", tools);
        card.put("trustLevel", TRUST_OFFICIAL);
        card.put("source", "plugento");
        card.put("generatedAt", Instant.now().toString());
        return card;
    }

    private static Map<String, Object> tool(String name, String description) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        return tool;
    }
}
