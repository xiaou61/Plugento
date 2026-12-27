package io.github.xiaou61.plugento.codesandbox.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.codesandbox.config.CodeSandboxProperties;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OpenSandboxCodeSandboxRuntimeTest {

    private static final String DEFAULT_SSE = """
            {"type":"init","text":"starting"}

            {"type":"stdout","text":"hello\\n"}

            {"type":"result","results":{"text":"40"}}

            {"type":"stderr","text":"warn\\n"}

            {"type":"execution_complete"}

            """;

    @Test
    @DisplayName("OpenSandbox Code Interpreter：按 (workspace,run) 复用沙箱与上下文、解析 SSE 输出、销毁清理")
    void executesAndReusesKernelPerRun() throws Exception {
        AtomicInteger creates = new AtomicInteger();
        AtomicInteger contexts = new AtomicInteger();
        AtomicInteger codeCalls = new AtomicInteger();
        AtomicInteger deletes = new AtomicInteger();
        AtomicReference<String> lastCodeBody = new AtomicReference<>();
        AtomicReference<String> execdHeader = new AtomicReference<>();
        AtomicReference<String> createBody = new AtomicReference<>();
        AtomicReference<String> apiKey = new AtomicReference<>();
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.setExecutor(Executors.newCachedThreadPool());
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("POST".equals(method) && "/v1/sandboxes".equals(path)) {
                int n = creates.incrementAndGet();
                createBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                apiKey.set(exchange.getRequestHeaders().getFirst("OPEN-SANDBOX-API-KEY"));
                json(exchange, 202, "{\"id\":\"sb-" + n + "\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.matches("/v1/sandboxes/sb-\\d+")) {
                String id = path.substring(path.lastIndexOf('/') + 1);
                json(exchange, 200, "{\"id\":\"" + id + "\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.matches("/v1/sandboxes/sb-\\d+/endpoints/44772")) {
                json(exchange, 200, "{\"endpoint\":\"127.0.0.1:" + port(http)
                        + "\",\"headers\":{\"X-Execd\":\"1\"}}");
            } else if ("POST".equals(method) && "/code/context".equals(path)) {
                contexts.incrementAndGet();
                execdHeader.set(exchange.getRequestHeaders().getFirst("X-Execd"));
                exchange.getRequestBody().readAllBytes();
                json(exchange, 200, "{\"language\":\"python\",\"id\":\"ctx-1\"}");
            } else if ("POST".equals(method) && "/code".equals(path)) {
                codeCalls.incrementAndGet();
                lastCodeBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] bytes = DEFAULT_SSE.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            } else if ("DELETE".equals(method) && path.matches("/v1/sandboxes/sb-\\d+")) {
                deletes.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else {
                json(exchange, 404, "{}");
            }
        });
        http.start();
        OpenSandboxCodeSandboxRuntime runtime = new OpenSandboxCodeSandboxRuntime(props(http), null);
        try {
            CodeSandboxRuntime.ExecutionResult first = runtime.execute(
                    new CodeSandboxRuntime.ExecutionRequest(1, 2, 3, "print('hi')", 5, 20000));
            assertThat(first.stdout()).isEqualTo("hello\n40\n");
            assertThat(first.stderr()).isEqualTo("warn\n");
            assertThat(first.errorType()).isNull();
            assertThat(first.timedOut()).isFalse();
            assertThat(creates.get()).isEqualTo(1);
            assertThat(contexts.get()).isEqualTo(1);
            assertThat(execdHeader.get()).isEqualTo("1");
            assertThat(apiKey.get()).isEqualTo("test-key");
            assertThat(createBody.get())
                    .contains("opensandbox/code-interpreter:v1.1.0")
                    .contains("\"plugentoRunId\":\"3\"")
                    .contains("\"cpu\":\"1\"")
                    .contains("\"memory\":\"1Gi\"")
                    .contains("\"networkPolicy\":{\"defaultAction\":\"deny\",\"egress\":[]}")
                    .contains("\"entrypoint\":[\"/opt/code-interpreter/code-interpreter.sh\"]");
            assertThat(lastCodeBody.get())
                    .contains("\"code\":\"print('hi')\"")
                    .contains("\"id\":\"ctx-1\"")
                    .contains("\"language\":\"python\"");

            runtime.execute(new CodeSandboxRuntime.ExecutionRequest(1, 2, 3, "x = 4", 5, 20000));
            assertThat(creates.get()).isEqualTo(1);
            assertThat(contexts.get()).isEqualTo(1);
            assertThat(codeCalls.get()).isEqualTo(2);

            runtime.execute(new CodeSandboxRuntime.ExecutionRequest(1, 2, 4, "y = 1", 5, 20000));
            assertThat(creates.get()).isEqualTo(2);
            assertThat(contexts.get()).isEqualTo(2);
            assertThat(deletes.get()).isEqualTo(0);
        } finally {
            runtime.close();
            http.stop(0);
        }
        assertThat(deletes.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("OpenSandbox Code Interpreter：输出截断与 error 事件映射")
    void truncatesOutputAndMapsErrorEvent() throws Exception {
        String sse = """
                {"type":"stdout","text":"1234567890"}

                {"type":"stderr","text":"warning!!"}

                {"type":"error","error":{"ename":"ValueError","evalue":"boom"}}

                {"type":"execution_complete"}

                """;
        HttpServer http = startSimpleServer(sse, 0);
        OpenSandboxCodeSandboxRuntime runtime = new OpenSandboxCodeSandboxRuntime(props(http), null);
        try {
            CodeSandboxRuntime.ExecutionResult result = runtime.execute(
                    new CodeSandboxRuntime.ExecutionRequest(1, 2, 3, "raise ValueError('boom')", 5, 5));
            assertThat(result.stdout()).isEqualTo("12345");
            assertThat(result.stdoutTruncated()).isTrue();
            assertThat(result.stderr()).isEqualTo("warni");
            assertThat(result.stderrTruncated()).isTrue();
            assertThat(result.errorType()).isEqualTo("ValueError");
            assertThat(result.errorMessage()).isEqualTo("boom");
        } finally {
            runtime.close();
            http.stop(0);
        }
    }

    @Test
    @DisplayName("OpenSandbox Code Interpreter：兼容 data: 前缀与 text/plain 结果，缺少结束事件视为失败")
    void supportsDataPrefixAndRequiresTerminalEvent() throws Exception {
        String legacy = """
                data: {"type":"stdout","text":"hello\\n"}

                data: {"type":"result","results":{"text/plain":"40"}}

                data: {"type":"execution_complete"}

                """;
        HttpServer http = startSimpleServer(legacy, 0);
        OpenSandboxCodeSandboxRuntime runtime = new OpenSandboxCodeSandboxRuntime(props(http), null);
        try {
            CodeSandboxRuntime.ExecutionResult result = runtime.execute(
                    new CodeSandboxRuntime.ExecutionRequest(1, 2, 3, "print('hi')", 5, 20000));
            assertThat(result.stdout()).isEqualTo("hello\n40\n");
            assertThat(result.errorType()).isNull();
        } finally {
            runtime.close();
            http.stop(0);
        }

        String truncated = "{\"type\":\"stdout\",\"text\":\"partial\"}\n\n";
        HttpServer broken = startSimpleServer(truncated, 0);
        OpenSandboxCodeSandboxRuntime brokenRuntime = new OpenSandboxCodeSandboxRuntime(props(broken), null);
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> brokenRuntime.execute(
                    new CodeSandboxRuntime.ExecutionRequest(1, 2, 3, "print('hi')", 5, 20000)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("execution_complete");
        } finally {
            brokenRuntime.close();
            broken.stop(0);
        }
    }

    @Test
    @DisplayName("OpenSandbox Code Interpreter：Jupyter 未就绪时重试创建上下文")
    void retriesContextCreationUntilReady() throws Exception {
        AtomicInteger contexts = new AtomicInteger();
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.setExecutor(Executors.newCachedThreadPool());
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            exchange.getRequestBody().readAllBytes();
            if ("POST".equals(method) && "/v1/sandboxes".equals(path)) {
                json(exchange, 202, "{\"id\":\"sb-1\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.matches("/v1/sandboxes/sb-\\d+")) {
                json(exchange, 200, "{\"id\":\"sb-1\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.matches("/v1/sandboxes/sb-\\d+/endpoints/44772")) {
                json(exchange, 200, "{\"endpoint\":\"127.0.0.1:" + port(http) + "\",\"headers\":{}}");
            } else if ("POST".equals(method) && "/code/context".equals(path)) {
                if (contexts.incrementAndGet() == 1) {
                    json(exchange, 503, "{\"message\":\"jupyter starting\"}");
                } else {
                    json(exchange, 200, "{\"language\":\"python\",\"id\":\"ctx-1\"}");
                }
            } else if ("POST".equals(method) && "/code".equals(path)) {
                byte[] bytes = DEFAULT_SSE.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            } else if ("DELETE".equals(method) && path.matches("/v1/sandboxes/sb-\\d+")) {
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else {
                json(exchange, 404, "{}");
            }
        });
        http.start();
        OpenSandboxCodeSandboxRuntime runtime = new OpenSandboxCodeSandboxRuntime(props(http), null);
        try {
            CodeSandboxRuntime.ExecutionResult result = runtime.execute(
                    new CodeSandboxRuntime.ExecutionRequest(1, 2, 3, "print(1)", 5, 20000));
            assertThat(result.stdout()).startsWith("hello\n40\n");
            assertThat(contexts.get()).isEqualTo(2);
        } finally {
            runtime.close();
            http.stop(0);
        }
    }

    @Test
    @DisplayName("OpenSandbox Code Interpreter：执行超时销毁沙箱并返回超时结果")
    void timeoutDestroysSandbox() throws Exception {
        AtomicInteger deletes = new AtomicInteger();
        AtomicInteger creates = new AtomicInteger();
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.setExecutor(Executors.newCachedThreadPool());
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("POST".equals(method) && "/v1/sandboxes".equals(path)) {
                int n = creates.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                json(exchange, 202, "{\"id\":\"sb-" + n + "\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.matches("/v1/sandboxes/sb-\\d+")) {
                String id = path.substring(path.lastIndexOf('/') + 1);
                json(exchange, 200, "{\"id\":\"" + id + "\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.matches("/v1/sandboxes/sb-\\d+/endpoints/44772")) {
                json(exchange, 200, "{\"endpoint\":\"127.0.0.1:" + port(http) + "\",\"headers\":{}}");
            } else if ("POST".equals(method) && "/code/context".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                json(exchange, 200, "{\"language\":\"python\",\"id\":\"ctx-1\"}");
            } else if ("POST".equals(method) && "/code".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                try {
                    exchange.sendResponseHeaders(500, -1);
                } catch (IOException ignored) {
                    // 客户端已断开
                }
                exchange.close();
            } else if ("DELETE".equals(method) && path.matches("/v1/sandboxes/sb-\\d+")) {
                deletes.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else {
                json(exchange, 404, "{}");
            }
        });
        http.start();
        OpenSandboxCodeSandboxRuntime runtime = new OpenSandboxCodeSandboxRuntime(props(http), null);
        try {
            CodeSandboxRuntime.ExecutionResult result = runtime.execute(
                    new CodeSandboxRuntime.ExecutionRequest(1, 2, 3, "while True: pass", 1, 20000));
            assertThat(result.timedOut()).isTrue();
            assertThat(result.errorType()).isEqualTo("TimeoutError");
            assertThat(result.errorMessage()).contains("超时");
            long deadline = System.currentTimeMillis() + 5000;
            while (deletes.get() == 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertThat(deletes.get()).isGreaterThanOrEqualTo(1);
        } finally {
            runtime.close();
            http.stop(0);
        }
    }

    private static HttpServer startSimpleServer(String sse, long codeDelayMs) throws IOException {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.setExecutor(Executors.newCachedThreadPool());
        AtomicInteger creates = new AtomicInteger();
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("POST".equals(method) && "/v1/sandboxes".equals(path)) {
                int n = creates.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                json(exchange, 202, "{\"id\":\"sb-" + n + "\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.matches("/v1/sandboxes/sb-\\d+")) {
                String id = path.substring(path.lastIndexOf('/') + 1);
                json(exchange, 200, "{\"id\":\"" + id + "\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.matches("/v1/sandboxes/sb-\\d+/endpoints/44772")) {
                json(exchange, 200, "{\"endpoint\":\"127.0.0.1:" + port(http) + "\",\"headers\":{}}");
            } else if ("POST".equals(method) && "/code/context".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                json(exchange, 200, "{\"language\":\"python\",\"id\":\"ctx-1\"}");
            } else if ("POST".equals(method) && "/code".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                if (codeDelayMs > 0) {
                    try {
                        Thread.sleep(codeDelayMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                try {
                    byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                    exchange.sendResponseHeaders(200, bytes.length == 0 ? -1 : bytes.length);
                    if (bytes.length > 0) {
                        exchange.getResponseBody().write(bytes);
                    }
                    exchange.close();
                } catch (IOException ignored) {
                    // 超时后客户端已断开
                }
            } else if ("DELETE".equals(method) && path.matches("/v1/sandboxes/sb-\\d+")) {
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else {
                json(exchange, 404, "{}");
            }
        });
        http.start();
        return http;
    }

    private static CodeSandboxProperties props(HttpServer http) {
        return new CodeSandboxProperties(true, "docker", "python:3.12-slim", "none", 10, 60, 20000,
                "opensandbox", "http://127.0.0.1:" + port(http), "test-key",
                "opensandbox/code-interpreter:v1.1.0", "1", "1Gi", 1800);
    }

    private static int port(HttpServer server) {
        return server.getAddress().getPort();
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
