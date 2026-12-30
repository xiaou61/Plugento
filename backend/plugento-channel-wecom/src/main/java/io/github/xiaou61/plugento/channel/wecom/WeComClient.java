package io.github.xiaou61.plugento.channel.wecom;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.channel.ChannelCard;
import io.github.xiaou61.plugento.kernel.api.identity.WeComCredentialProvider;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/** 企业微信应用消息 API 客户端（access_token 缓存 + 失效重试；文本与按钮互动模板卡片）。 */
public class WeComClient {

    private static final Logger log = LoggerFactory.getLogger(WeComClient.class);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(8);
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private record CachedToken(String token, Instant expiresAt) {}

    private final Map<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    public String getAccessToken(WeComCredentialProvider.Credentials creds) {
        String cacheKey = creds.corpId() + "\u0000" + creds.secret();
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return cached.token();
        }
        String url = creds.apiBase() + "/cgi-bin/gettoken?corpid=" + enc(creds.corpId())
                + "&corpsecret=" + enc(creds.secret());
        JsonNode node = get(url);
        if (node.path("errcode").asInt(0) != 0) {
            throw new IllegalStateException("获取企业微信 access_token 失败：errcode="
                    + node.path("errcode").asInt() + " " + node.path("errmsg").asText(""));
        }
        String token = node.path("access_token").asText("");
        if (token.isBlank()) {
            throw new IllegalStateException("企业微信未返回 access_token");
        }
        long expiresIn = Math.max(60, node.path("expires_in").asLong(7200));
        tokenCache.put(cacheKey, new CachedToken(token, Instant.now().plusSeconds(expiresIn - 30)));
        return token;
    }

    private void invalidate(WeComCredentialProvider.Credentials creds) {
        tokenCache.remove(creds.corpId() + "\u0000" + creds.secret());
    }

    public void sendText(WeComCredentialProvider.Credentials creds, String touser, String content) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("touser", touser);
        body.put("msgtype", "text");
        body.put("agentid", parseAgentId(creds.agentId()));
        body.put("text", Map.of("content", Utils.oneLine(content, 2000)));
        sendWithRetry(creds, body);
    }

    public void sendConfirmCard(WeComCredentialProvider.Credentials creds, String touser, String taskId,
            String toolName, String argumentsPreview) {
        sendCard(creds, touser, taskId, ChannelCard.confirmation(taskId, toolName, argumentsPreview));
    }

    /** 把统一卡片模型渲染为企业微信 template_card（button_interaction）并发送。 */
    public void sendCard(WeComCredentialProvider.Credentials creds, String touser, String taskId,
            ChannelCard channelCard) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("card_type", "button_interaction");
        card.put("task_id", taskId);
        card.put("main_title", Map.of("title", Utils.oneLine(channelCard.title(), 26),
                "desc", Utils.oneLine(channelCard.markdown(), 100)));
        card.put("sub_title_text", Utils.oneLine(channelCard.markdown(), 260));
        card.put("horizontal_content_list", List.of(
                Map.of("keyname", "确认单号", "value", taskId)));
        List<Map<String, Object>> buttons = new ArrayList<>();
        for (ChannelCard.Button button : channelCard.buttons()) {
            boolean approve = button.action() == ChannelCard.Action.CONFIRM
                    || button.action() == ChannelCard.Action.APPROVE;
            String key = button.action() == ChannelCard.Action.CUSTOM && button.payload() != null
                    && !button.payload().isBlank() ? button.payload()
                    : approve ? "approve" : "reject";
            buttons.add(Map.of("text", Utils.oneLine(button.label(), 20), "style", approve ? 1 : 2, "key", key));
        }
        if (buttons.isEmpty()) {
            buttons.add(Map.of("text", "同意执行", "style", 1, "key", "approve"));
            buttons.add(Map.of("text", "拒绝", "style", 2, "key", "reject"));
        }
        card.put("button_list", buttons);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("touser", touser);
        body.put("msgtype", "template_card");
        body.put("agentid", parseAgentId(creds.agentId()));
        body.put("template_card", card);
        sendWithRetry(creds, body);
    }

    private void sendWithRetry(WeComCredentialProvider.Credentials creds, Map<String, Object> body) {
        String token = getAccessToken(creds);
        JsonNode response = postSend(creds, token, body);
        int errcode = response.path("errcode").asInt(0);
        if (errcode == 40014 || errcode == 42001) {
            invalidate(creds);
            token = getAccessToken(creds);
            response = postSend(creds, token, body);
            errcode = response.path("errcode").asInt(0);
        }
        if (errcode != 0) {
            throw new IllegalStateException("企业微信消息发送失败：errcode=" + errcode
                    + " " + response.path("errmsg").asText(""));
        }
    }

    private JsonNode postSend(WeComCredentialProvider.Credentials creds, String token, Map<String, Object> body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(creds.apiBase() + "/cgi-bin/message/send?access_token=" + enc(token)))
                    .timeout(HTTP_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Utils.stringify(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("企业微信消息接口异常：HTTP " + response.statusCode());
            }
            return Utils.jsonMapper().readTree(response.body());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("企业微信消息接口不可用：" + e.getClass().getSimpleName(), e);
        }
    }

    private static JsonNode get(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(HTTP_TIMEOUT)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("企业微信接口异常：HTTP " + response.statusCode());
            }
            return Utils.jsonMapper().readTree(response.body());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.warn("调用企业微信接口失败：{}", e.getMessage());
            throw new IllegalStateException("企业微信接口不可用：" + e.getClass().getSimpleName(), e);
        }
    }

    private static int parseAgentId(String agentId) {
        try {
            return Integer.parseInt(agentId);
        } catch (NumberFormatException e) {
            throw new IllegalStateException("企业微信 AgentId 必须为数字：" + agentId);
        }
    }

    private static String enc(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

}
