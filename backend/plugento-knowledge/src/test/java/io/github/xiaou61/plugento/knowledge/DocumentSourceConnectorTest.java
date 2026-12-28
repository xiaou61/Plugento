package io.github.xiaou61.plugento.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DocumentSourceConnectorTest {

    @Test
    @DisplayName("文档源连接器：http-json、Confluence（basic auth + HTML 转文本）与飞书云文档 raw_content")
    void fetchesThreeConnectorTypes() throws Exception {
        AtomicReference<String> confluenceAuth = new AtomicReference<>();
        AtomicReference<String> feishuAuth = new AtomicReference<>();
        AtomicInteger tokenCalls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getRawQuery();
            if ("/json".equals(path)) {
                respond(exchange, 200, "[{\"title\":\"制度\",\"content\":\"差旅标准 500 元\"}]");
            } else if ("/rest/api/content".equals(path)) {
                confluenceAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                assertThat(query).contains("spaceKey=ENG").contains("type=page");
                respond(exchange, 200, "{\"results\":[{\"id\":\"1\",\"title\":\"发布流程\",\"body\":{\"storage\":"
                        + "{\"value\":\"<p>先评审</p><p>再<b>发布</b></p>\"}}}]}");
            } else if ("/open-apis/auth/v3/tenant_access_token/internal".equals(path)) {
                tokenCalls.incrementAndGet();
                respond(exchange, 200, "{\"code\":0,\"tenant_access_token\":\"tok-1\",\"expire\":7200}");
            } else if ("/open-apis/docx/v1/documents/doxcnA/raw_content".equals(path)) {
                feishuAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                respond(exchange, 200, "{\"code\":0,\"data\":{\"content\":\"# 飞书标题\\n正文内容\"}}");
            } else {
                respond(exchange, 404, "{}");
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            DocumentSourceConnector connector = new DocumentSourceConnector();
            List<DocumentSourceConnector.SourceDoc> json = connector.fetch("http-json",
                    "{\"url\":\"" + base + "/json\"}", Map.of());
            assertThat(json).hasSize(1);
            assertThat(json.get(0).title()).isEqualTo("制度");

            List<DocumentSourceConnector.SourceDoc> confluence = connector.fetch("confluence",
                    "{\"baseUrl\":\"" + base + "\",\"spaceKey\":\"ENG\"}",
                    Map.of("email", "qa@example.com", "apiToken", "token-1"));
            assertThat(confluence).hasSize(1);
            assertThat(confluence.get(0).content()).contains("先评审").contains("再发布").doesNotContain("<p>");
            assertThat(confluenceAuth.get()).isEqualTo("Basic " + java.util.Base64.getEncoder()
                    .encodeToString("qa@example.com:token-1".getBytes(StandardCharsets.UTF_8)));

            List<DocumentSourceConnector.SourceDoc> feishu = connector.fetch("feishu-docx",
                    "{\"apiBaseUrl\":\"" + base + "\",\"documentIds\":[\"doxcnA\"]}",
                    Map.of("appId", "cli_a", "appSecret", "sec"));
            assertThat(feishu).hasSize(1);
            assertThat(feishu.get(0).title()).contains("doxcnA");
            assertThat(feishu.get(0).content()).contains("飞书标题");
            assertThat(feishuAuth.get()).isEqualTo("Bearer tok-1");
            assertThat(tokenCalls.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("文档源连接器：配置与凭据校验")
    void validatesConfigAndSecrets() {
        assertThatThrownBy(() -> DocumentSourceConnector.validate("unknown", "{}", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocumentSourceConnector.validate("confluence",
                "{\"baseUrl\":\"http://127.0.0.1\",\"spaceKey\":\"ENG\"}", Map.of("email", "a")))
                .hasMessageContaining("apiToken");
        assertThatThrownBy(() -> DocumentSourceConnector.validate("feishu-docx", "{\"documentIds\":[]}",
                Map.of("appId", "a", "appSecret", "b")))
                .hasMessageContaining("documentIds");
        assertThat(DocumentSourceConnector.htmlToText("<p>A&nbsp;&amp;&nbsp;B</p>")).isEqualTo("A & B");
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
