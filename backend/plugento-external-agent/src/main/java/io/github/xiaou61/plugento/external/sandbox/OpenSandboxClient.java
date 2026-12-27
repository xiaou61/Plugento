package io.github.xiaou61.plugento.external.sandbox;

import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.Texts;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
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
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * OpenSandbox 1.3.x 最小 REST 客户端（手写 java.net.http，不引入外部 SDK）：
 * 建箱 / 查状态 / 列表 / 取服务端点 / 续期 / 销毁 / execd 文件上传。
 * 鉴权头 OPEN-SANDBOX-API-KEY；入参出参按 OpenSandbox 1.2/1.3 公共接口。
 */
public final class OpenSandboxClient {

    public record SandboxInfo(String id, String state, String reason, String message, Map<String, String> metadata) {}

    public record Endpoint(String endpoint, Map<String, String> headers) {}

    private final String baseUrl;
    private final String apiKey;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public OpenSandboxClient(String baseUrl, String apiKey) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    public String createSandbox(String image, List<String> entrypoint, Map<String, Object> metadata,
            int timeoutSeconds, String cpu, String memory) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("image", Map.of("uri", image));
        body.put("timeout", timeoutSeconds);
        body.put("resourceLimits", Map.of("cpu", cpu, "memory", memory));
        body.put("metadata", metadata);
        if (entrypoint != null && !entrypoint.isEmpty()) {
            body.put("entrypoint", entrypoint);
        }
        JsonNode root = parse(send("POST", "/v1/sandboxes", Json.stringify(body), Duration.ofSeconds(30)).body());
        String id = root.path("id").asText("");
        if (id.isBlank()) {
            throw new IllegalStateException("OpenSandbox 创建响应缺少沙箱 ID");
        }
        return id;
    }

    public SandboxInfo getSandbox(String sandboxId) {
        return toInfo(parse(send("GET", "/v1/sandboxes/" + encode(sandboxId), null, Duration.ofSeconds(10)).body()));
    }

    public List<SandboxInfo> listSandboxes() {
        List<SandboxInfo> out = new ArrayList<>();
        for (int page = 1; page <= 50; page++) {
            JsonNode root = parse(send("GET", "/v1/sandboxes?page=" + page + "&pageSize=100", null,
                    Duration.ofSeconds(10)).body());
            JsonNode items = root.path("items");
            if (!items.isArray()) {
                break;
            }
            for (JsonNode item : items) {
                out.add(toInfo(item));
            }
            if (!root.path("pagination").path("hasNextPage").asBoolean(false)) {
                break;
            }
        }
        return out;
    }

    public Endpoint endpoint(String sandboxId, int port) {
        JsonNode root = parse(send("GET", "/v1/sandboxes/" + encode(sandboxId) + "/endpoints/" + port
                + "?use_server_proxy=true", null, Duration.ofSeconds(10)).body());
        String endpoint = root.path("endpoint").asText("");
        if (endpoint.isBlank()) {
            throw new IllegalStateException("OpenSandbox 端点响应缺少 endpoint");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        JsonNode headerNode = root.path("headers");
        if (headerNode.isObject()) {
            for (Map.Entry<String, JsonNode> entry : headerNode.properties()) {
                if (entry.getValue() != null && entry.getValue().isTextual()) {
                    headers.put(entry.getKey(), entry.getValue().asText());
                }
            }
        }
        return new Endpoint(endpoint, headers);
    }

    public void renew(String sandboxId, Instant expiresAt) {
        send("POST", "/v1/sandboxes/" + encode(sandboxId) + "/renew-expiration",
                Json.stringify(Map.of("expiresAt", expiresAt.toString())), Duration.ofSeconds(10));
    }

    public void deleteSandbox(String sandboxId) {
        if (sandboxId == null || sandboxId.isBlank() || baseUrl.isBlank()) {
            return;
        }
        HttpRequest.Builder builder = request("/v1/sandboxes/" + encode(sandboxId), Duration.ofSeconds(10));
        builder.DELETE();
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300 && response.statusCode() != 404) {
                throw new IllegalStateException("OpenSandbox 删除沙箱失败，HTTP " + response.statusCode() + detail(response));
            }
        } catch (IOException e) {
            throw new IllegalStateException("OpenSandbox 删除沙箱请求失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenSandbox 删除沙箱请求被中断", e);
        }
    }

    /**
     * 上传单个文件到 execd 文件 API（multipart：metadata + file）；execd 端点不需要 API Key，但需带端点 headers。
     * metadata 必须是带 filename 的文件 part（execd 只从 form.File["metadata"] 读取），mode 为八进制整数（如 600）。
     */
    public void uploadFile(Endpoint endpoint, String path, byte[] content, Integer mode, String scheme) {
        String boundary = "plugento-" + UUID.randomUUID();
        byte[] body = multipart(boundary, path, content, mode);
        String url = joinUrl(endpoint.endpoint(), "/files/upload", scheme, baseUrl);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        applyDataPlaneHeaders(builder, endpoint.headers());
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("OpenSandbox 文件上传失败，HTTP " + response.statusCode() + detail(response));
            }
        } catch (IOException e) {
            throw new IllegalStateException("OpenSandbox 文件上传请求失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenSandbox 文件上传请求被中断", e);
        }
    }

    private void applyDataPlaneHeaders(HttpRequest.Builder builder, Map<String, String> headers) {
        headers.forEach(builder::header);
        if (!apiKey.isBlank() && headers.keySet().stream().noneMatch(k -> k.equalsIgnoreCase("OPEN-SANDBOX-API-KEY"))) {
            builder.header("OPEN-SANDBOX-API-KEY", apiKey);
        }
    }

    /**
     * 数据面 URL 拼接。server-proxy 端点在部分部署（server.toml eip 只写裸 IP）下会缺端口，
     * 此时若 host 与配置的 base URL 相同，则沿用 base URL 的显式端口。
     */
    static String joinUrl(String endpoint, String path, String scheme, String baseUrl) {
        String base = endpoint == null ? "" : endpoint.trim();
        if (base.startsWith("//")) {
            base = scheme + ":" + base;
        } else if (!base.matches("^[A-Za-z][A-Za-z0-9+.-]*://.*")) {
            base = scheme + "://" + base;
        }
        base = base.replaceAll("/+$", "");
        base = fillBasePort(base, baseUrl);
        return base + path;
    }

    private static String fillBasePort(String url, String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return url;
        }
        try {
            URI target = URI.create(url);
            URI base = URI.create(baseUrl.trim());
            if (target.getPort() != -1 || base.getPort() <= 0 || target.getHost() == null || base.getHost() == null
                    || !target.getHost().equalsIgnoreCase(base.getHost())) {
                return url;
            }
            String host = target.getHost().contains(":") ? "[" + target.getHost() + "]" : target.getHost();
            String rawPath = target.getRawPath() == null ? "" : target.getRawPath();
            return target.getScheme() + "://" + host + ":" + base.getPort() + rawPath;
        } catch (RuntimeException e) {
            return url;
        }
    }

    private static byte[] multipart(String boundary, String path, byte[] content, Integer mode) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("path", path);
        if (mode != null) {
            metadata.put("mode", mode);
        }
        String filename = safeFilename(path == null ? "file" : path.substring(path.lastIndexOf('/') + 1));
        write(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"metadata\"; filename=\"metadata\"\r\n"
                + "Content-Type: application/json\r\n\r\n" + Json.stringify(metadata) + "\r\n");
        write(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n");
        out.writeBytes(content == null ? new byte[0] : content);
        write(out, "\r\n--" + boundary + "--\r\n");
        return out.toByteArray();
    }

    /** multipart 头里的 filename 不允许出现引号、反斜杠或控制字符。 */
    private static String safeFilename(String name) {
        if (name == null || name.isBlank()) {
            return "file";
        }
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            out.append(c == '"' || c == '\\' || c < 0x20 || c == 0x7f ? '_' : c);
        }
        return out.length() == 0 ? "file" : out.toString();
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> send(String method, String path, String body, Duration timeout) {
        HttpRequest.Builder builder = request(path, timeout);
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("OpenSandbox 请求失败，HTTP " + response.statusCode() + detail(response));
            }
            return response;
        } catch (IOException e) {
            throw new IllegalStateException("OpenSandbox 请求失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenSandbox 请求被中断", e);
        }
    }

    private HttpRequest.Builder request(String path, Duration timeout) {
        if (baseUrl.isBlank()) {
            throw new IllegalStateException("未配置 OpenSandbox 服务地址");
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout);
        if (!apiKey.isBlank()) {
            builder.header("OPEN-SANDBOX-API-KEY", apiKey);
        }
        return builder;
    }

    private static JsonNode parse(String body) {
        try {
            JsonNode node = Json.mapper().readTree(body == null || body.isBlank() ? "{}" : body);
            return node == null ? Json.mapper().createObjectNode() : node;
        } catch (Exception e) {
            throw new IllegalStateException("OpenSandbox 响应不是合法 JSON：" + Texts.truncate(body, 200), e);
        }
    }

    private static SandboxInfo toInfo(JsonNode node) {
        JsonNode status = node.path("status");
        Map<String, String> metadata = new LinkedHashMap<>();
        JsonNode metaNode = node.path("metadata");
        if (metaNode.isObject()) {
            for (Map.Entry<String, JsonNode> entry : metaNode.properties()) {
                if (entry.getValue() != null && entry.getValue().isTextual()) {
                    metadata.put(entry.getKey(), entry.getValue().asText());
                }
            }
        }
        return new SandboxInfo(node.path("id").asText(""), status.path("state").asText(""),
                status.path("reason").asText(""), status.path("message").asText(""), metadata);
    }

    private static String encode(String value) {
        return value == null ? "" : java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String detail(HttpResponse<String> response) {
        String body = response.body() == null ? "" : response.body().replaceAll("\\s+", " ").trim();
        return body.isEmpty() ? "" : "：" + Texts.truncate(body, 300);
    }
}
