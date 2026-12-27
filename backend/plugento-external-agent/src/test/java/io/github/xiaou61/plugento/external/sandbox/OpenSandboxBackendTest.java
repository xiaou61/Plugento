package io.github.xiaou61.plugento.external.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.external.config.ExternalAgentProperties;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OpenSandboxBackendTest {

    @Test
    @DisplayName("OPENSANDBOX 后端：按会话创建并复用沙箱、带 metadata/entrypoint、续期并在删除会话时销毁")
    void createsAndReusesSandboxPerSession() throws Exception {
        AtomicInteger creates = new AtomicInteger();
        AtomicInteger renews = new AtomicInteger();
        AtomicInteger deletes = new AtomicInteger();
        AtomicReference<String> createBody = new AtomicReference<>();
        AtomicReference<String> createKey = new AtomicReference<>();
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("POST".equals(method) && "/v1/sandboxes".equals(path)) {
                creates.incrementAndGet();
                createBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                createKey.set(exchange.getRequestHeaders().getFirst("OPEN-SANDBOX-API-KEY"));
                json(exchange, 202, "{\"id\":\"sb-1\",\"status\":{\"state\":\"Pending\"}}");
            } else if ("GET".equals(method) && "/v1/sandboxes/sb-1".equals(path)) {
                json(exchange, 200, "{\"id\":\"sb-1\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.startsWith("/v1/sandboxes/sb-1/endpoints/44772")) {
                json(exchange, 200, "{\"endpoint\":\"127.0.0.1:" + port(http) + "\",\"headers\":{}}");
            } else if ("POST".equals(method) && "/v1/sandboxes/sb-1/renew-expiration".equals(path)) {
                renews.incrementAndGet();
                json(exchange, 200, "{}");
            } else if ("DELETE".equals(method) && "/v1/sandboxes/sb-1".equals(path)) {
                deletes.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else if ("GET".equals(method) && "/v1/sandboxes".equals(path)) {
                json(exchange, 200, "{\"items\":[],\"pagination\":{\"page\":1,\"pageSize\":100,\"totalItems\":0,"
                        + "\"totalPages\":0,\"hasNextPage\":false}}");
            } else {
                json(exchange, 404, "{}");
            }
        });
        http.start();
        try {
            String baseUrl = "http://127.0.0.1:" + port(http);
            ExternalAgentProperties props = props(baseUrl, 18765);
            OpenSandboxBackend backend = new OpenSandboxBackend(props, new OpenSandboxClient(baseUrl, "test-key"));

            assertThat(backend.available()).isTrue();
            SandboxSession first = backend.open(new SandboxSpec(7, 8, 9, "img:test"));
            assertThat(first).isNotNull();
            assertThat(creates.get()).isEqualTo(1);
            assertThat(renews.get()).isEqualTo(1);
            assertThat(createKey.get()).isEqualTo("test-key");
            assertThat(createBody.get())
                    .contains("\"uri\":\"img:test\"")
                    .contains("plugento-acp-ws-bridge.mjs --host 0.0.0.0 --port 18765")
                    .contains("\"plugentoWorkspaceId\":\"7\"")
                    .contains("\"plugentoSessionId\":\"8\"");

            backend.open(new SandboxSpec(7, 8, 10, "img:test"));
            assertThat(creates.get()).isEqualTo(1);
            assertThat(renews.get()).isEqualTo(2);

            backend.deleteSessionData(7, 8);
            assertThat(deletes.get()).isEqualTo(1);
        } finally {
            http.stop(0);
        }
    }

    @Test
    @DisplayName("OPENSANDBOX 未配置地址时不可用，open 拒绝")
    void unavailableWithoutUrl() {
        ExternalAgentProperties props = new ExternalAgentProperties(true, "data/x", "DOCKER", "docker", "bridge",
                1800, "plugento-agent-runtime:latest");
        OpenSandboxBackend backend = new OpenSandboxBackend(props);
        assertThat(backend.available()).isFalse();
        assertThatThrownBy(() -> backend.open(new SandboxSpec(1, 2, 3, "img")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PLUGENTO_EXTERNAL_OPENSANDBOX_URL");
        assertThat(new SandboxLauncher(props).modes()).containsExactly("LOCAL", "DOCKER");
    }

    @Test
    @DisplayName("OPENSANDBOX 沙箱会话：附件经文件 API 上传到 /workspace，命令与环境写入配置后经 WebSocket 桥收发 ACP 行")
    void uploadsFilesAndBridgesAcpOverWebSocket() throws Exception {
        AtomicReference<String> uploaded = new AtomicReference<>();
        ServerSocket wsServer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        int wsPort = wsServer.getLocalPort();
        AtomicReference<String> received = new AtomicReference<>();
        CountDownLatch receivedLatch = new CountDownLatch(1);
        Thread wsThread = new Thread(() -> serveWebSocket(wsServer, received, receivedLatch), "test-ws");
        wsThread.setDaemon(true);
        wsThread.start();

        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("GET".equals(method) && "/v1/sandboxes".equals(path)) {
                json(exchange, 200, "{\"items\":[],\"pagination\":{\"page\":1,\"pageSize\":100,\"totalItems\":0,"
                        + "\"totalPages\":0,\"hasNextPage\":false}}");
            } else if ("POST".equals(method) && "/v1/sandboxes".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                json(exchange, 202, "{\"id\":\"sb-2\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && "/v1/sandboxes/sb-2".equals(path)) {
                json(exchange, 200, "{\"id\":\"sb-2\",\"status\":{\"state\":\"Running\"}}");
            } else if ("GET".equals(method) && path.startsWith("/v1/sandboxes/sb-2/endpoints/44772")) {
                json(exchange, 200, "{\"endpoint\":\"127.0.0.1:" + port(http) + "\",\"headers\":{}}");
            } else if ("GET".equals(method) && path.startsWith("/v1/sandboxes/sb-2/endpoints/18765")) {
                json(exchange, 200, "{\"endpoint\":\"127.0.0.1:" + wsPort + "/proxy/18765\",\"headers\":{}}");
            } else if ("POST".equals(method) && path.endsWith("/renew-expiration")) {
                json(exchange, 200, "{}");
            } else if ("POST".equals(method) && "/files/upload".equals(path)) {
                uploaded.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                json(exchange, 200, "{}");
            } else if ("DELETE".equals(method)) {
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else {
                json(exchange, 404, "{}");
            }
        });
        http.start();
        try {
            String baseUrl = "http://127.0.0.1:" + port(http);
            OpenSandboxBackend backend = new OpenSandboxBackend(props(baseUrl, 18765),
                    new OpenSandboxClient(baseUrl, "test-key"));
            SandboxSession session = backend.open(new SandboxSpec(1, 2, 3, "plugento-agent-runtime:latest"));
            session.writeFile("note.txt", "hello".getBytes(StandardCharsets.UTF_8));
            assertThat(uploaded.get())
                    .contains("\"/workspace/note.txt\"")
                    .contains("hello");

            SandboxProcess process = session.start(List.of("plugento-pi-acp.sh"), Map.of("OPENAI_API_KEY", "k"));
            assertThat(uploaded.get())
                    .contains("\"/workspace/.plugento-acp.json\"")
                    .contains("name=\"metadata\"; filename=\"metadata\"")
                    .contains("\"mode\":600")
                    .contains("plugento-pi-acp.sh")
                    .contains("OPENAI_API_KEY");
            try (BufferedReader out = new BufferedReader(
                    new InputStreamReader(process.stdout(), StandardCharsets.UTF_8));
                    BufferedReader err = new BufferedReader(
                            new InputStreamReader(process.stderr(), StandardCharsets.UTF_8))) {
                assertThat(out.readLine()).isEqualTo("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}");
                assertThat(err.readLine()).isEqualTo("stderr-line");
            }
            assertThat(process.cwd()).isEqualTo("/workspace");
            assertThat(process.alive()).isTrue();
            OutputStream stdin = process.stdin();
            stdin.write("{\"jsonrpc\":\"2.0\",\"method\":\"initialize\"}\n".getBytes(StandardCharsets.UTF_8));
            stdin.flush();
            assertThat(receivedLatch.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(received.get()).isEqualTo("{\"jsonrpc\":\"2.0\",\"method\":\"initialize\"}");
            process.destroy();
            assertThat(process.alive()).isFalse();
        } finally {
            http.stop(0);
            wsServer.close();
        }
    }

    @Test
    @DisplayName("OPENSANDBOX 桥连接：server proxy 握手后立即关闭视为未就绪")
    void rejectsImmediatelyClosedBridge() throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            try (Socket socket = server.accept()) {
                InputStream in = socket.getInputStream();
                StringBuilder request = new StringBuilder();
                int c;
                while ((c = in.read()) != -1) {
                    request.append((char) c);
                    if (request.length() >= 4 && request.toString().endsWith("\r\n\r\n")) {
                        break;
                    }
                }
                String key = null;
                for (String line : request.toString().split("\r\n")) {
                    if (line.toLowerCase().startsWith("sec-websocket-key:")) {
                        key = line.substring(line.indexOf(':') + 1).trim();
                    }
                }
                String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                        .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.UTF_8)));
                OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                        + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(new byte[] {(byte) 0x88, 0x02, 0x03, (byte) 0xF3});
                out.flush();
                Thread.sleep(200);
            } catch (Exception ignored) {
                // 测试桩
            }
        }, "test-ws-close");
        thread.setDaemon(true);
        thread.start();
        try {
            HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
            URI uri = URI.create("ws://127.0.0.1:" + server.getLocalPort() + "/");
            assertThatThrownBy(() -> OpenSandboxProcess.connect(http, uri, Map.of()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("立即关闭");
        } finally {
            server.close();
        }
    }

    private static ExternalAgentProperties props(String url, int bridgePort) {
        return new ExternalAgentProperties(true, "data/x", "DOCKER", "docker", "bridge", 1800,
                "plugento-agent-runtime:latest", url, "test-key", bridgePort, "1", "1Gi", 1800);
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

    private static void serveWebSocket(ServerSocket server, AtomicReference<String> received,
            CountDownLatch receivedLatch) {
        try (Socket socket = server.accept()) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            StringBuilder request = new StringBuilder();
            int c;
            while ((c = in.read()) != -1) {
                request.append((char) c);
                if (request.length() >= 4 && request.substring(request.length() - 4).equals("\r\n\r\n")) {
                    break;
                }
            }
            String key = null;
            for (String line : request.toString().split("\r\n")) {
                if (line.toLowerCase().startsWith("sec-websocket-key:")) {
                    key = line.substring(line.indexOf(':') + 1).trim();
                }
            }
            String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.UTF_8)));
            out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            writeTextFrame(out, "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}");
            writeTextFrame(out, "\u0001stderr-line");

            DataInputStream data = new DataInputStream(in);
            String message = null;
            while (message == null) {
                int b0 = data.readUnsignedByte();
                int b1 = data.readUnsignedByte();
                int opcode = b0 & 0x0f;
                boolean masked = (b1 & 0x80) != 0;
                long length = b1 & 0x7f;
                if (length == 126) {
                    length = data.readUnsignedShort();
                } else if (length == 127) {
                    length = data.readLong();
                }
                byte[] mask = masked ? new byte[4] : null;
                if (masked) {
                    data.readFully(mask);
                }
                byte[] payload = new byte[(int) length];
                data.readFully(payload);
                if (masked) {
                    for (int i = 0; i < payload.length; i++) {
                        payload[i] ^= mask[i % 4];
                    }
                }
                if (opcode == 0x1) {
                    message = new String(payload, StandardCharsets.UTF_8);
                } else if (opcode == 0x8) {
                    break;
                }
            }
            if (message != null) {
                received.set(message);
                receivedLatch.countDown();
            }
        } catch (Exception ignored) {
            // 测试结束关闭连接
        }
    }

    private static void writeTextFrame(OutputStream out, String text) throws IOException {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(0x81);
        if (payload.length < 126) {
            frame.write(payload.length);
        } else if (payload.length < 65536) {
            frame.write(126);
            frame.write(payload.length >> 8);
            frame.write(payload.length & 0xff);
        } else {
            frame.write(127);
            for (int i = 7; i >= 0; i--) {
                frame.write((int) (((long) payload.length >> (8 * i)) & 0xff));
            }
        }
        frame.write(payload);
        out.write(frame.toByteArray());
        out.flush();
    }
}
