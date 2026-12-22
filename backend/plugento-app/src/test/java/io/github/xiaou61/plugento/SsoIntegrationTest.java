package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SsoIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Test
    @DisplayName("OIDC 与企业微信网页授权：配置管理、登录跳转、回调建会话、自动开通成员与审计")
    void ssoLoginFlows() throws Exception {
        cleanup();
        HttpServer idp = mockIdp();
        idp.start();
        String idpBase = "http://127.0.0.1:" + idp.getAddress().getPort();
        try {
            String adminToken = login("admin", "plugento-dev");

            // OIDC provider
            Map<String, Object> oidcConfig = new LinkedHashMap<>();
            oidcConfig.put("issuer", idpBase + "/oidc");
            oidcConfig.put("clientId", "client-1");
            oidcConfig.put("scopes", "openid profile email");
            oidcConfig.put("allowedDomains", "example.com");
            oidcConfig.put("autoProvision", true);
            HttpResponse<String> createdOidc = send("POST", "/api/v1/admin/sso-providers", Map.of(
                    "key", "mock-oidc", "kind", "oidc", "name", "Mock OIDC",
                    "enabled", true, "config", oidcConfig, "secret", "client-secret"), adminToken);
            assertThat(createdOidc.statusCode()).isEqualTo(200);
            assertThat(createdOidc.body()).contains("Mock OIDC").contains("\"hasSecret\":true")
                    .doesNotContain("client-secret");

            HttpResponse<String> publicProviders = send("GET", "/api/v1/auth/sso/providers", null, null);
            assertThat(publicProviders.statusCode()).isEqualTo(200);
            assertThat(publicProviders.body()).contains("mock-oidc").contains("OIDC");

            HttpResponse<String> oidcLogin = send("GET", "/api/v1/auth/sso/mock-oidc/login?returnTo=/", null, null);
            assertThat(oidcLogin.statusCode()).isEqualTo(302);
            String authorizeLocation = oidcLogin.headers().firstValue("Location").orElseThrow();
            assertThat(authorizeLocation).startsWith(idpBase + "/oidc/authorize")
                    .contains("code_challenge=").contains("code_challenge_method=S256").contains("state=");
            String oidcState = queryParam(authorizeLocation, "state");

            HttpResponse<String> oidcCallback = send("GET",
                    "/api/v1/auth/sso/mock-oidc/callback?code=oidc-code&state=" + oidcState, null, null);
            assertThat(oidcCallback.statusCode()).isEqualTo(302);
            String oidcCookie = cookieOf(oidcCallback);
            assertThat(cookieOf(oidcCallback)).isNotBlank();
            HttpResponse<String> me = send("GET", "/api/v1/auth/me", null, oidcCookie);
            assertThat(me.statusCode()).isEqualTo(200);
            JsonNode meNode = JSON.readTree(me.body());
            assertThat(meNode.get("username").asText()).isEqualTo("alice");
            assertThat(meNode.get("displayName").asText()).isEqualTo("Alice");
            assertThat(meNode.get("role").asText()).isEqualTo("MEMBER");
            long aliceId = meNode.get("id").asLong();

            // 同 identity 二次登录复用同一用户
            HttpResponse<String> oidcLogin2 = send("GET", "/api/v1/auth/sso/mock-oidc/login", null, null);
            String state2 = queryParam(oidcLogin2.headers().firstValue("Location").orElseThrow(), "state");
            HttpResponse<String> oidcCallback2 = send("GET",
                    "/api/v1/auth/sso/mock-oidc/callback?code=oidc-code&state=" + state2, null, null);
            assertThat(oidcCallback2.statusCode()).isEqualTo(302);
            JsonNode me2 = JSON.readTree(send("GET", "/api/v1/auth/me", null, cookieOf(oidcCallback2)).body());
            assertThat(me2.get("id").asLong()).isEqualTo(aliceId);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM users WHERE username = 'alice'", Long.class)).isEqualTo(1L);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'auth.sso.login' AND actor_id = ?",
                    Long.class, aliceId)).isGreaterThanOrEqualTo(1L);

            // WeCom provider
            Map<String, Object> wecomConfig = new LinkedHashMap<>();
            wecomConfig.put("corpId", "corp-1");
            wecomConfig.put("agentId", "1000002");
            wecomConfig.put("apiBase", idpBase + "/wecom");
            wecomConfig.put("authorizeEndpoint", idpBase + "/wecom/oauth/authorize");
            wecomConfig.put("autoProvision", true);
            HttpResponse<String> createdWecom = send("POST", "/api/v1/admin/sso-providers", Map.of(
                    "key", "wecom-test", "kind", "wecom", "name", "企业微信",
                    "enabled", true, "config", wecomConfig, "secret", "wecom-secret"), adminToken);
            assertThat(createdWecom.statusCode()).isEqualTo(200);
            assertThat(createdWecom.body()).contains("企业微信").doesNotContain("wecom-secret");

            HttpResponse<String> wecomLogin = send("GET", "/api/v1/auth/sso/wecom-test/login?returnTo=/admin/", null, null);
            assertThat(wecomLogin.statusCode()).isEqualTo(302);
            String wecomLocation = wecomLogin.headers().firstValue("Location").orElseThrow();
            assertThat(wecomLocation).startsWith(idpBase + "/wecom/oauth/authorize")
                    .contains("appid=corp-1").contains("redirect_uri=");
            String wecomState = queryParam(wecomLocation, "state");
            HttpResponse<String> wecomCallback = send("GET",
                    "/api/v1/auth/sso/wecom-test/callback?code=wecom-code&state=" + wecomState, null, null);
            assertThat(wecomCallback.statusCode()).isEqualTo(302);
            assertThat(wecomCallback.headers().firstValue("Location").orElse("")).isEqualTo("/admin/");
            JsonNode wecomMe = JSON.readTree(send("GET", "/api/v1/auth/me", null, cookieOf(wecomCallback)).body());
            assertThat(wecomMe.get("username").asText()).isEqualTo("zhangsan");
            assertThat(wecomMe.get("displayName").asText()).isEqualTo("张三");
            assertThat(wecomMe.get("role").asText()).isEqualTo("MEMBER");

            // 停用后公开列表消失且登录入口拒绝
            long wecomId = JSON.readTree(createdWecom.body()).get("id").asLong();
            assertThat(send("PATCH", "/api/v1/admin/sso-providers/" + wecomId,
                    Map.of("enabled", false), adminToken).statusCode()).isEqualTo(200);
            assertThat(send("GET", "/api/v1/auth/sso/wecom-test/login", null, null).statusCode()).isEqualTo(401);
            assertThat(send("GET", "/api/v1/auth/sso/providers", null, null).body()).doesNotContain("wecom-test");
        } finally {
            idp.stop(0);
            cleanup();
        }
    }

    private HttpServer mockIdp() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oidc/.well-known/openid-configuration", exchange -> {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            json(exchange, 200, "{\"issuer\":\"" + base + "/oidc\","
                    + "\"authorization_endpoint\":\"" + base + "/oidc/authorize\","
                    + "\"token_endpoint\":\"" + base + "/oidc/token\","
                    + "\"userinfo_endpoint\":\"" + base + "/oidc/userinfo\"}");
        });
        server.createContext("/oidc/token", exchange -> {
            exchange.getRequestBody().readAllBytes();
            json(exchange, 200, "{\"access_token\":\"oidc-at\",\"token_type\":\"Bearer\"}");
        });
        server.createContext("/oidc/userinfo", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer oidc-at".equals(auth)) {
                json(exchange, 401, "{\"error\":\"bad token\"}");
                return;
            }
            json(exchange, 200, "{\"sub\":\"u-1001\",\"email\":\"alice@example.com\","
                    + "\"name\":\"Alice\",\"preferred_username\":\"alice\"}");
        });
        server.createContext("/wecom/cgi-bin/gettoken", exchange ->
                json(exchange, 200, "{\"errcode\":0,\"access_token\":\"wecom-at\"}"));
        server.createContext("/wecom/cgi-bin/auth/getuserinfo", exchange ->
                json(exchange, 200, "{\"errcode\":0,\"userid\":\"zhangsan\"}"));
        server.createContext("/wecom/cgi-bin/user/get", exchange ->
                json(exchange, 200, "{\"errcode\":0,\"userid\":\"zhangsan\",\"name\":\"张三\","
                        + "\"email\":\"zhangsan@example.com\"}"));
        return server;
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void cleanup() {
        try {
            jdbcTemplate.update("DELETE FROM sso_login_states");
            jdbcTemplate.update("DELETE FROM sso_providers WHERE provider_key IN ('mock-oidc', 'wecom-test')");
            List<Long> userIds = jdbcTemplate.queryForList(
                    "SELECT user_id FROM external_identities WHERE provider_kind IN ('oidc', 'wecom') "
                            + "AND subject IN ('u-1001', 'zhangsan')", Long.class);
            for (Long userId : userIds) {
                jdbcTemplate.update("DELETE FROM memberships WHERE user_id = ?", userId);
                jdbcTemplate.update("DELETE FROM auth_sessions WHERE user_id = ?", userId);
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            }
            jdbcTemplate.update("DELETE FROM external_identities WHERE provider_kind IN ('oidc', 'wecom') "
                    + "AND subject IN ('u-1001', 'zhangsan')");
        } catch (RuntimeException ignored) {
            // 清理失败不阻塞测试结果判定
        }
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return cookieOf(response);
    }

    private static String cookieOf(HttpResponse<String> response) {
        String raw = response.headers().firstValue("Set-Cookie").orElse("");
        return raw.isEmpty() ? "" : raw.split(";", 2)[0];
    }

    private static String queryParam(String url, String name) {
        String query = URI.create(url).getRawQuery();
        for (String part : query.split("&")) {
            int idx = part.indexOf('=');
            if (idx > 0 && URLDecoder.decode(part.substring(0, idx), StandardCharsets.UTF_8).equals(name)) {
                return URLDecoder.decode(part.substring(idx + 1), StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("缺少查询参数：" + name);
    }

    private HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
