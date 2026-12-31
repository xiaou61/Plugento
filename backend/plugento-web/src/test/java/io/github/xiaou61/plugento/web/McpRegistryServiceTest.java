package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.common.RateLimitExceededException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpRegistryServiceTest {

    private static final String SAMPLE = """
            {
              "servers": [
                {
                  "server": {
                    "name": "com.modelcontextprotocol/filesystem",
                    "title": "Filesystem",
                    "description": "Read and write local files",
                    "version": "1.2.0",
                    "repository": {"url": "https://github.com/modelcontextprotocol/servers", "source": "github"},
                    "remotes": [{"type": "streamable-http", "url": "https://mcp.example.com/fs",
                                 "headers": [{"name": "Authorization", "isSecret": true}]}]
                  },
                  "_meta": {"io.modelcontextprotocol.registry/official": {"isLatest": true, "updatedAt": "2026-12-01T00:00:00Z"}}
                },
                {
                  "server": {
                    "name": "io.github.someone/pdf-reader",
                    "description": "Extract text from PDF",
                    "version": "0.3.0",
                    "repository": {"url": "https://github.com/someone/pdf-reader"},
                    "packages": [{
                      "registryType": "npm",
                      "identifier": "@someone/pdf-mcp",
                      "environmentVariables": [
                        {"name": "PDF_API_KEY", "isRequired": true, "isSecret": true},
                        {"name": "PDF_BASE_URL", "isRequired": false}
                      ]
                    }]
                  },
                  "_meta": {"io.modelcontextprotocol.registry/official": {"isLatest": true}}
                },
                {
                  "server": {
                    "name": "io.github.someone/pdf-reader",
                    "description": "Old version",
                    "version": "0.2.0",
                    "remotes": [{"type": "sse", "url": "https://old.example.com/sse"}]
                  },
                  "_meta": {"io.modelcontextprotocol.registry/official": {"isLatest": false}}
                }
              ],
              "metadata": {"nextCursor": "abc", "count": 3}
            }
            """;

    private HttpServer server;
    private final AtomicReference<Integer> status = new AtomicReference<>(200);
    private final AtomicReference<String> payload = new AtomicReference<>(SAMPLE);
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicReference<String> lastQuery = new AtomicReference<>("");

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v0/servers", exchange -> {
            hits.incrementAndGet();
            lastQuery.set(exchange.getRequestURI().getRawQuery());
            byte[] body = payload.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private McpRegistryProperties props(String baseUrl, int rateLimit, int cacheSeconds, boolean allowPrivate) {
        return new McpRegistryProperties(true, baseUrl, "", 3000, rateLimit, cacheSeconds, allowPrivate, "0.0.2-rc.1");
    }

    @Test
    @DisplayName("解析 Registry 载荷：信任分级、远程 HTTP 与 npm 包预填、必填/密钥配置、去重最新版本")
    void parsesRegistryPayload() {
        List<McpRegistryService.RegistryServer> items = McpRegistryService.parseRegistryPayload(
                Utils.jsonMapper().readTree(SAMPLE));
        assertThat(items).hasSize(2);
        McpRegistryService.RegistryServer official = items.get(0);
        assertThat(official.registryId()).isEqualTo("com.modelcontextprotocol/filesystem");
        assertThat(official.name()).isEqualTo("Filesystem");
        assertThat(official.trustLevel()).isEqualTo("official");
        assertThat(official.verified()).isTrue();
        assertThat(official.transport()).isEqualTo("http");
        assertThat(official.url()).isEqualTo("https://mcp.example.com/fs");
        assertThat(official.requiredConfig()).containsExactly("Authorization");
        assertThat(official.secretConfig()).containsExactly("Authorization");
        assertThat(official.repositoryUrl()).contains("github.com/modelcontextprotocol");
        assertThat(official.updatedAt()).isEqualTo("2026-12-01T00:00:00Z");
        assertThat(official.prefillRef()).isEqualTo("filesystem");
        assertThat(official.source()).isEqualTo("official-registry");

        McpRegistryService.RegistryServer community = items.get(1);
        assertThat(community.registryId()).isEqualTo("io.github.someone/pdf-reader");
        assertThat(community.version()).isEqualTo("0.3.0");
        assertThat(community.trustLevel()).isEqualTo("community");
        assertThat(community.verified()).isFalse();
        assertThat(community.transport()).isEqualTo("stdio");
        assertThat(community.command()).containsExactly("npx", "-y", "@someone/pdf-mcp");
        assertThat(community.url()).isEmpty();
        assertThat(community.requiredConfig()).containsExactly("PDF_API_KEY", "PDF_BASE_URL");
        assertThat(community.secretConfig()).containsExactly("PDF_API_KEY");
        assertThat(community.prefillRef()).isEqualTo("pdf-reader");

        assertThat(McpRegistryService.parseRegistryPayload(Utils.jsonMapper().readTree("{}"))).isEmpty();
        assertThat(McpRegistryService.parseRegistryPayload(null)).isEmpty();
    }

    @Test
    @DisplayName("查询官方 Registry：URL 编码关键词、返回条目与 nextCursor、命中短缓存不重复请求")
    void searchNormalizesAndCaches() throws Exception {
        String base = startServer();
        McpRegistryService service = new McpRegistryService(props(base, 30, 60, true));
        McpRegistryService.RegistrySearchResult first = service.search(7L, "pdf 表格", 5, null);
        assertThat(first.available()).isTrue();
        assertThat(first.degraded()).isFalse();
        assertThat(first.items()).hasSize(2);
        assertThat(first.nextCursor()).isEqualTo("abc");
        assertThat(hits.get()).isEqualTo(1);
        assertThat(lastQuery.get()).contains("limit=5").contains("search=pdf+%E8%A1%A8%E6%A0%BC");

        McpRegistryService.RegistrySearchResult cached = service.search(7L, "PDF 表格", 5, null);
        assertThat(cached.items()).hasSize(2);
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("每用户限流：超过每分钟上限返回 429 语义（RateLimitExceededException）")
    void rateLimitsPerUser() throws Exception {
        String base = startServer();
        McpRegistryService service = new McpRegistryService(props(base, 1, 0, true));
        assertThat(service.search(1L, "a", 5, null).available()).isTrue();
        assertThatThrownBy(() -> service.search(1L, "b", 5, null))
                .isInstanceOf(RateLimitExceededException.class)
                .hasMessageContaining("频繁");
        assertThat(service.search(2L, "a", 5, null).available()).isTrue();
    }

    @Test
    @DisplayName("失败降级：优先返回陈旧缓存（stale/degraded），无缓存时返回不可用提示；连续失败触发熔断")
    void degradesOnUpstreamFailure() throws Exception {
        String base = startServer();
        McpRegistryService service = new McpRegistryService(props(base, 0, 0, true));
        assertThat(service.search(1L, "pdf", 5, null).items()).hasSize(2);

        status.set(500);
        McpRegistryService.RegistrySearchResult stale = service.search(1L, "pdf", 5, null);
        assertThat(stale.available()).isTrue();
        assertThat(stale.degraded()).isTrue();
        assertThat(stale.stale()).isTrue();
        assertThat(stale.items()).hasSize(2);
        assertThat(stale.message()).contains("缓存");

        McpRegistryService.RegistrySearchResult missing = service.search(1L, "unknown", 5, null);
        assertThat(missing.available()).isFalse();
        assertThat(missing.degraded()).isTrue();
        assertThat(missing.items()).isEmpty();
        assertThat(missing.message()).contains("暂不可用").contains("Server Card");
        // 第二次失败达到熔断阈值（连续 3 次）
        assertThat(service.search(1L, "unknown2", 5, null).available()).isFalse();

        int hitsBeforeCircuit = hits.get();
        McpRegistryService.RegistrySearchResult circuit = service.search(1L, "another", 5, null);
        assertThat(circuit.available()).isFalse();
        assertThat(circuit.message()).contains("熔断");
        assertThat(hits.get()).isEqualTo(hitsBeforeCircuit);
    }

    @Test
    @DisplayName("SSRF：默认拒绝回环/私网 Registry 地址并降级提示；allowPrivateHost=true 允许本地镜像")
    void blocksPrivateRegistryHostByDefault() throws Exception {
        String base = startServer();
        McpRegistryService blocked = new McpRegistryService(props(base, 0, 0, false));
        McpRegistryService.RegistrySearchResult result = blocked.search(1L, "pdf", 5, null);
        assertThat(result.available()).isFalse();
        assertThat(result.message()).contains("不能指向回环、内网或链路本地地址");
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("关闭发现开关或参数非法时给出明确响应")
    void handlesDisabledAndInvalidInput() throws Exception {
        String base = startServer();
        McpRegistryProperties disabled = new McpRegistryProperties(false, base, "", 3000, 30, 60, true, "0.0.2-rc.1");
        McpRegistryService service = new McpRegistryService(disabled);
        assertThat(service.search(1L, "x", 5, null).available()).isFalse();
        assertThat(service.search(1L, "x", 5, null).message()).contains("未启用");
        assertThatThrownBy(() -> service.search(1L, "x".repeat(101), 5, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("100");
    }

    @Test
    @DisplayName("Server Card：优先使用 public-base-url，否则回退请求地址，不含凭据")
    void generatesKnowledgeServerCard() throws Exception {
        String base = startServer();
        McpRegistryProperties withPublic = new McpRegistryProperties(true, base, "https://plugento.example.com/",
                3000, 0, 0, true, "0.0.2-rc.1");
        Map<String, Object> card = new McpRegistryService(withPublic).serverCard("http://ignored");
        assertThat(card.get("serverCardVersion")).isEqualTo("1.0");
        assertThat(card.get("trustLevel")).isEqualTo("official");
        assertThat(card.get("source")).isEqualTo("plugento");
        @SuppressWarnings("unchecked")
        Map<String, Object> info = (Map<String, Object>) card.get("serverInfo");
        assertThat(info.get("name")).isEqualTo("plugento-knowledge");
        assertThat(info.get("version")).isEqualTo("0.0.2-rc.1");
        @SuppressWarnings("unchecked")
        Map<String, Object> transport = (Map<String, Object>) card.get("transport");
        assertThat(transport.get("type")).isEqualTo("streamable-http");
        assertThat(transport.get("url")).isEqualTo("https://plugento.example.com/api/v1/mcp");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tools = (List<Map<String, Object>>) card.get("tools");
        assertThat(tools).extracting(tool -> tool.get("name"))
                .containsExactly("list_knowledge_bases", "knowledge_search", "knowledge_fetch", "read_document");
        assertThat(Utils.stringify(card)).doesNotContain("pkb_1").doesNotContain("token\":");

        McpRegistryProperties withoutPublic = new McpRegistryProperties(true, base, "", 3000, 0, 0, true, "0.0.2-rc.1");
        Map<String, Object> derived = new McpRegistryService(withoutPublic).serverCard("https://admin.example.com/");
        @SuppressWarnings("unchecked")
        Map<String, Object> derivedTransport = (Map<String, Object>) derived.get("transport");
        assertThat(derivedTransport.get("url")).isEqualTo("https://admin.example.com/api/v1/mcp");
    }
}
