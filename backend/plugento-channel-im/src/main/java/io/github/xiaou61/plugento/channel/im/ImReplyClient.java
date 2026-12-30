package io.github.xiaou61.plugento.channel.im;

import io.github.xiaou61.plugento.common.util.Utils;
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
        body.put("text", Map.of("content", Utils.oneLine(text, 2000)));
        JsonNode response = postJson(URI.create(webhook), null, body);
        int errcode = response.path("errcode").asInt(0);
        if (errcode != 0) {
            throw new IllegalStateException("钉钉消息发送失败：errcode=" + errcode + " " + response.path("errmsg").asText(""));
        }
    }

    void sendFeishu(String appId, String apiBaseUrl, String appSecret, String openId, String text) {
        sendFeishuMessage(appId, apiBaseUrl, appSecret, "open_id", openId, "text",
                Utils.stringify(Map.of("text", Utils.oneLine(text, 3000))));
    }

    /** 发送到飞书群会话（receive_id_type=chat_id）或单聊（open_id）。 */
    void sendFeishuMessage(String appId, String apiBaseUrl, String appSecret, String receiveIdType,
            String receiveId, String msgType, String contentJson) {
        String base = apiBaseUrl == null || apiBaseUrl.isBlank()
                ? DEFAULT_FEISHU_BASE : apiBaseUrl.trim().replaceAll("/+$", "");
        String token = tenantToken(base, appId, appSecret);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("receive_id", receiveId);
        body.put("msg_type", msgType);
        body.put("content", contentJson);
        JsonNode response = postJson(URI.create(base + "/open-apis/im/v1/messages?receive_id_type="
                + (receiveIdType == null || receiveIdType.isBlank() ? "open_id" : receiveIdType)), token, body);
        int code = response.path("code").asInt(0);
        if (code != 0) {
            throw new IllegalStateException("飞书消息发送失败：code=" + code + " " + response.path("msg").asText(""));
        }
    }

    /** 发送飞书交互卡片（interactive card），卡片 JSON 由 FeishuCardRenderer 渲染。 */
    void sendFeishuCard(String appId, String apiBaseUrl, String appSecret, String receiveIdType,
            String receiveId, Object card) {
        sendFeishuMessage(appId, apiBaseUrl, appSecret, receiveIdType, receiveId, "interactive",
                Utils.stringify(card));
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
                    .POST(HttpRequest.BodyPublishers.ofString(Utils.stringify(body), StandardCharsets.UTF_8));
            if (bearer != null && !bearer.isBlank()) {
                builder.header("Authorization", "Bearer " + bearer);
            }
            HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("IM 消息接口异常：HTTP " + response.statusCode());
            }
            return Utils.jsonMapper().readTree(response.body() == null || response.body().isBlank() ? "{}" : response.body());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.warn("调用 IM 消息接口失败：{}", e.getMessage());
            throw new IllegalStateException("IM 消息接口不可用：" + e.getClass().getSimpleName(), e);
        }
    }

}
