package io.github.xiaou61.plugento.knowledge.parse;

import io.github.xiaou61.plugento.common.util.Utils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 音频转写客户端（知识库 v2）：配置 plugento.knowledge.asr-url 后，
 * POST {asrUrl} {"fileName","mimeType","contentBase64","diarize":true}
 * → {"text":"...","segments":[{"speaker":"S1","startMs":0,"endMs":1000,"text":"..."}]}；未配置或失败返回 null。
 */
@Component
public class AsrClient {

    public record Segment(String speaker, long startMs, long endMs, String text) {}

    private final String asrUrl;
    private final String apiKey;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public AsrClient(@Value("${plugento.knowledge.asr-url:}") String asrUrl,
            @Value("${plugento.knowledge.asr-api-key:}") String apiKey) {
        this.asrUrl = asrUrl == null ? "" : asrUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    public boolean configured() {
        return !asrUrl.isEmpty();
    }

    /** 返回转写分段；整段文本时返回单个无说话人分段；未配置/失败返回 null。 */
    public List<Segment> transcribe(String fileName, String mimeType, byte[] bytes) {
        if (!configured() || bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("fileName", fileName);
            body.put("mimeType", mimeType == null ? "" : mimeType);
            body.put("contentBase64", Base64.getEncoder().encodeToString(bytes));
            body.put("diarize", true);
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(asrUrl))
                    .timeout(Duration.ofMinutes(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Utils.stringifyOrFallback(body, "{}")));
            if (!apiKey.isEmpty()) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return null;
            }
            JsonNode root = Utils.jsonMapper().readTree(response.body());
            List<Segment> segments = new ArrayList<>();
            JsonNode nodes = root.path("segments");
            if (nodes.isArray()) {
                for (JsonNode node : nodes) {
                    String text = node.path("text").asText("").trim();
                    if (text.isEmpty()) {
                        continue;
                    }
                    segments.add(new Segment(node.path("speaker").asText(""), node.path("startMs").asLong(0),
                            node.path("endMs").asLong(0), text));
                }
            }
            if (segments.isEmpty()) {
                String text = root.path("text").asText("").trim();
                if (text.isEmpty()) {
                    return null;
                }
                segments.add(new Segment("", 0, 0, text));
            }
            return segments;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
