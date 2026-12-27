package io.github.xiaou61.plugento.codesandbox.runtime;

import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.Texts;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * OpenSandbox 1.3.x 最小 REST 客户端（代码执行 B2 专用，无第三方 SDK）：
 * 建箱 / 查状态 / 取 execd 端点 / 销毁 / 创建代码上下文 / SSE 执行代码。
 */
final class OpenSandboxClient {

    record Endpoint(String endpoint, Map<String, String> headers) {}

    record RunCode(String stdout, String stderr, String errorType, String errorMessage) {}

    private final String baseUrl;
    private final String apiKey;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    OpenSandboxClient(String baseUrl, String apiKey) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    String createSandbox(String image, List<String> entrypoint, Map<String, Object> metadata,
            int timeoutSeconds, String cpu, String memory) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("image", Map.of("uri", image));
        body.put("timeout", timeoutSeconds);
        body.put("resourceLimits", Map.of("cpu", cpu, "memory", memory));
        body.put("metadata", metadata);
        if (entrypoint != null && !entrypoint.isEmpty()) {
            body.put("entrypoint", entrypoint);
        }
        // 与本地 Docker 代码沙箱（--network none）对齐：代码执行沙箱默认禁止出站网络。
        Map<String, Object> networkPolicy = new LinkedHashMap<>();
        networkPolicy.put("defaultAction", "deny");
        networkPolicy.put("egress", List.of());
        body.put("networkPolicy", networkPolicy);
        JsonNode root = parse(send("POST", "/v1/sandboxes", Json.stringify(body), Duration.ofSeconds(30)).body());
        String id = root.path("id").asText("");
        if (id.isBlank()) {
            throw new IllegalStateException("OpenSandbox 创建响应缺少沙箱 ID");
        }
        return id;
    }

    JsonNode getSandbox(String sandboxId) {
        return parse(send("GET", "/v1/sandboxes/" + encode(sandboxId), null, Duration.ofSeconds(10)).body());
    }

    Endpoint endpoint(String sandboxId, int port) {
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

    void deleteSandbox(String sandboxId) {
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

    String createContext(Endpoint execd, String language) {
        HttpRequest request = execdRequest(execd, "/code/context")
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(Map.of("language", language)),
                        StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("OpenSandbox 创建代码上下文失败，HTTP " + response.statusCode()
                        + detail(response));
            }
            String id = parse(response.body()).path("id").asText("");
            if (id.isBlank()) {
                throw new IllegalStateException("OpenSandbox 创建代码上下文响应缺少 id");
            }
            return id;
        } catch (IOException e) {
            throw new IllegalStateException("OpenSandbox 创建代码上下文请求失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenSandbox 创建代码上下文请求被中断", e);
        }
    }

    /** 执行代码并读取 /code 的 SSE 事件流（stdout/stderr/result/error），输出最多保留 capChars*2+16 字符。 */
    RunCode runCode(Endpoint execd, String contextId, String code, int maxOutputChars) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("language", "python");
        context.put("id", contextId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("context", context);
        HttpRequest request = execdRequest(execd, "/code")
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .timeout(Duration.ofSeconds(600))
                .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(body), StandardCharsets.UTF_8))
                .build();
        int cap = Math.max(1024, maxOutputChars * 2 + 16);
        StringBuilder stdout = new StringBuilder();
        StringBuilder stderr = new StringBuilder();
        String errorType = null;
        String errorMessage = null;
        boolean terminal = false;
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String text;
                try (InputStream in = response.body()) {
                    text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
                throw new IllegalStateException("OpenSandbox 代码执行失败，HTTP " + response.statusCode()
                        + (text.isBlank() ? "" : "：" + Texts.truncate(text.replaceAll("\\s+", " ").trim(), 300)));
            }
            StringBuilder data = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (!data.isEmpty()) {
                            Outcome outcome = dispatch(data.toString(), stdout, stderr, cap);
                            if (outcome.error() != null) {
                                errorType = outcome.error().type;
                                errorMessage = outcome.error().message;
                            }
                            terminal = terminal || outcome.terminal();
                            data.setLength(0);
                        }
                        continue;
                    }
                    if (line.startsWith("data:")) {
                        if (!data.isEmpty()) {
                            data.append('\n');
                        }
                        data.append(line.length() > 5 ? line.substring(5).trim() : "");
                    } else if (line.startsWith(":")) {
                        // SSE 注释 / keepalive
                    } else if (line.startsWith("event:") || line.startsWith("id:") || line.startsWith("retry:")) {
                        // SSE 元数据行
                    } else if (line.trim().startsWith("{")) {
                        // execd 1.3.x 的 /code 直接输出裸 JSON 帧（payload + 空行），不是 data: 前缀
                        if (!data.isEmpty()) {
                            data.append('\n');
                        }
                        data.append(line.trim());
                    }
                }
                if (!data.isEmpty()) {
                    Outcome outcome = dispatch(data.toString(), stdout, stderr, cap);
                    if (outcome.error() != null) {
                        errorType = outcome.error().type;
                        errorMessage = outcome.error().message;
                    }
                    terminal = terminal || outcome.terminal();
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("OpenSandbox 代码执行请求失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenSandbox 代码执行请求被中断", e);
        }
        if (!terminal) {
            throw new IllegalStateException("OpenSandbox 代码执行流提前结束（未收到 execution_complete 或 error 事件）");
        }
        return new RunCode(stdout.toString(), stderr.toString(), errorType, errorMessage);
    }

    private record ErrorHolder(String type, String message) {}

    private record Outcome(ErrorHolder error, boolean terminal) {}

    private static Outcome dispatch(String data, StringBuilder stdout, StringBuilder stderr, int cap) {
        JsonNode node;
        try {
            node = Json.mapper().readTree(data);
        } catch (Exception ignored) {
            return new Outcome(null, false);
        }
        if (node == null || !node.isObject()) {
            return new Outcome(null, false);
        }
        String type = node.path("type").asText("");
        switch (type) {
            case "stdout" -> appendCapped(stdout, node.path("text").asText(""), cap);
            case "stderr" -> appendCapped(stderr, node.path("text").asText(""), cap);
            case "result" -> {
                // execd 1.3.x 把 Jupyter 的 text/plain 改名为 text 输出；兼容旧版 text/plain。
                JsonNode results = node.path("results");
                String text = results.path("text").asText("");
                if (text.isEmpty()) {
                    text = results.path("text/plain").asText("");
                }
                if (!text.isEmpty()) {
                    appendCapped(stdout, text, cap);
                    if (!text.endsWith("\n")) {
                        appendCapped(stdout, "\n", cap);
                    }
                }
            }
            case "error" -> {
                JsonNode error = node.path("error");
                String name = error.path("ename").asText("Error");
                String message = error.path("evalue").asText("");
                return new Outcome(new ErrorHolder(name, message), true);
            }
            case "execution_complete" -> {
                return new Outcome(null, true);
            }
            default -> {
                // execution_count / execution_complete / init / ping / status 等不影响结果
            }
        }
        return new Outcome(null, false);
    }

    private static void appendCapped(StringBuilder out, String text, int cap) {
        if (text == null || text.isEmpty() || out.length() >= cap) {
            return;
        }
        int remaining = cap - out.length();
        out.append(text.length() <= remaining ? text : text.substring(0, remaining));
    }

    private HttpRequest.Builder execdRequest(Endpoint endpoint, String path) {
        String url = joinUrl(endpoint.endpoint(), path, httpScheme(), baseUrl);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url));
        endpoint.headers().forEach(builder::header);
        if (!apiKey.isBlank() && endpoint.headers().keySet().stream()
                .noneMatch(k -> k.equalsIgnoreCase("OPEN-SANDBOX-API-KEY"))) {
            builder.header("OPEN-SANDBOX-API-KEY", apiKey);
        }
        return builder;
    }

    private String httpScheme() {
        return baseUrl.regionMatches(true, 0, "https://", 0, 8) ? "https" : "http";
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

    private static String encode(String value) {
        return value == null ? "" : java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String detail(HttpResponse<String> response) {
        String body = response.body() == null ? "" : response.body().replaceAll("\\s+", " ").trim();
        return body.isEmpty() ? "" : "：" + Texts.truncate(body, 300);
    }
}
