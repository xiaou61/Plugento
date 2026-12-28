package io.github.xiaou61.plugento.channel.im;

import io.github.xiaou61.plugento.common.util.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/** 钉钉会话 Webhook 与飞书开放平台消息发送客户端（飞书 tenant_access_token 内存缓存）。 */
final class ImReplyClient {

    private static final Logger log = LoggerFactory.getLogger(ImReplyClient.class);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(8);
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private static final String DEFAULT_FEISHU_BASE = "https://open.feishu.cn";

    private record CachedToken(String token, Instant expiresAt) {}

    private final Map<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    void sendDingTalk(String webhook, String text) {
        if (webhook == null || !(webhook.startsWith("http://") || webhook.startsWith("https://"))) {
            throw new IllegalStateException("钉钉会话 Webhook 无效");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("msgtype", "text");
        body.put("text", Map.of("content", truncate(text, 2000)));
        JsonNode response = postJson(URI.create(webhook), null, body);
        int errcode = response.path("errcode").asInt(0);
        if (errcode != 0) {
            throw new IllegalStateException("钉钉消息发送失败：errcode=" + errcode + " " + response.path("errmsg").asText(""));
        }
    }

    void sendFeishu(String appId, String apiBaseUrl, String appSecret, String openId, String text) {
        String base = apiBaseUrl == null || apiBaseUrl.isBlank()
                ? DEFAULT_FEISHU_BASE : apiBaseUrl.trim().replaceAll("/+$", "");
        String token = tenantToken(base, appId, appSecret);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("receive_id", openId);
        body.put("msg_type", "text");
        body.put("content", Json.stringify(Map.of("text", truncate(text, 3000))));
        JsonNode response = postJson(URI.create(base + "/open-apis/im/v1/messages?receive_id_type=open_id"),
                token, body);
        int code = response.path("code").asInt(0);
        if (code != 0) {
            throw new IllegalStateException("飞书消息发送失败：code=" + code + " " + response.path("msg").asText(""));
        }
    }

    private String tenantToken(String base, String appId, String appSecret) {
        String cacheKey = base + "\u0000" + appId + "\u0000" + appSecret;
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return cached.token();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app_id", appId);
        body.put("app_secret", appSecret);
        JsonNode response = postJson(URI.create(base + "/open-apis/auth/v3/tenant_access_token/internal"), null, body);
        int code = response.path("code").asInt(0);
        String token = response.path("tenant_access_token").asText("");
        if (code != 0 || token.isBlank()) {
            throw new IllegalStateException("获取飞书 tenant_access_token 失败：code=" + code + " "
                    + response.path("msg").asText(""));
        }
        long expire = Math.max(60, response.path("expire").asLong(7200));
        tokenCache.put(cacheKey, new CachedToken(token, Instant.now().plusSeconds(expire - 30)));
        return token;
    }

    private static JsonNode postJson(URI uri, String bearer, Object body) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(HTTP_TIMEOUT)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(body), StandardCharsets.UTF_8));
            if (bearer != null && !bearer.isBlank()) {
                builder.header("Authorization", "Bearer " + bearer);
            }
            HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("IM 消息接口异常：HTTP " + response.statusCode());
            }
            return Json.mapper().readTree(response.body() == null || response.body().isBlank() ? "{}" : response.body());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.warn("调用 IM 消息接口失败：{}", e.getMessage());
            throw new IllegalStateException("IM 消息接口不可用：" + e.getClass().getSimpleName(), e);
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replaceAll("[\\r\\n]+", " ").trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max) + "…";
    }
}
