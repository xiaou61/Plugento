package io.github.xiaou61.plugento.knowledge.parse;

import io.github.xiaou61.plugento.common.util.Utils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * OCR 客户端（rc.3 知识库 Phase 3）：配置 plugento.knowledge.ocr-url 后，图片/扫描件 PDF 交给外部 OCR 服务
 * （POST {ocrUrl} {"fileName","mimeType","contentBase64"} → {"text":"..."}）；未配置时返回 null 由调用方降级。
 */
@Component
public class OcrClient {

    private final String ocrUrl;
    private final String apiKey;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public OcrClient(@Value("${plugento.knowledge.ocr-url:}") String ocrUrl,
            @Value("${plugento.knowledge.ocr-api-key:}") String apiKey) {
        this.ocrUrl = ocrUrl == null ? "" : ocrUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    public boolean configured() {
        return !ocrUrl.isEmpty();
    }

    /** 识别失败/未配置返回 null（不抛异常，调用方决定是否降级）。 */
    public String recognize(String fileName, String mimeType, byte[] bytes) {
        if (!configured() || bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("fileName", fileName);
            body.put("mimeType", mimeType == null ? "" : mimeType);
            body.put("contentBase64", Base64.getEncoder().encodeToString(bytes));
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(ocrUrl))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Utils.stringifyOrFallback(body, "{}")));
            if (!apiKey.isEmpty()) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return null;
            }
            JsonNode node = Utils.jsonMapper().readTree(response.body());
            String text = node.path("text").asText("");
            return text.isBlank() ? null : text.trim();
        } catch (Exception e) {
            return null;
        }
    }
}
