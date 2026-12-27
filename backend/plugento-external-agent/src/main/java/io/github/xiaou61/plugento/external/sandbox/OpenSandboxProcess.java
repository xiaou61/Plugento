package io.github.xiaou61.plugento.external.sandbox;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * OpenSandbox 远程进程句柄：经 execd 应用端口代理的 WebSocket 桥连接沙箱内 ACP 底座，
 * 上行每条文本帧 = 一行 ACP JSON-RPC，下行普通文本帧 = stdout 行，\u0001 前缀帧 = stderr 行。
 */
final class OpenSandboxProcess implements SandboxProcess {

    private static final char STDERR_PREFIX = '\u0001';

    private final WebSocket webSocket;
    private final PipedInputStream stdout;
    private final PipedInputStream stderr;
    private final PipedOutputStream stdoutSink;
    private final PipedOutputStream stderrSink;
    private final AtomicBoolean alive;
    private final Object sendLock = new Object();
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private volatile CompletableFuture<?> lastSend;

    private OpenSandboxProcess(WebSocket webSocket, PipedInputStream stdout, PipedInputStream stderr,
            PipedOutputStream stdoutSink, PipedOutputStream stderrSink, AtomicBoolean alive) {
        this.webSocket = webSocket;
        this.stdout = stdout;
        this.stderr = stderr;
        this.stdoutSink = stdoutSink;
        this.stderrSink = stderrSink;
        this.alive = alive;
    }

    static OpenSandboxProcess connect(HttpClient http, URI uri, Map<String, String> headers) {
        try {
            PipedInputStream stdoutIn = new PipedInputStream(65536);
            PipedInputStream stderrIn = new PipedInputStream(65536);
            PipedOutputStream stdoutSink = new PipedOutputStream(stdoutIn);
            PipedOutputStream stderrSink = new PipedOutputStream(stderrIn);
            AtomicBoolean alive = new AtomicBoolean(true);
            Listener listener = new Listener(stdoutSink, stderrSink, alive);
            WebSocket.Builder builder = http.newWebSocketBuilder().connectTimeout(java.time.Duration.ofSeconds(15));
            if (headers != null) {
                headers.forEach(builder::header);
            }
            WebSocket socket = builder.buildAsync(uri, listener).get(20, TimeUnit.SECONDS);
            // OpenSandbox server proxy 在后端桥未监听时会先 accept 再以 1011 关闭；
            // 短暂观察是否立即关闭，让调用方按桥未就绪重试而不是把空连接当成已启动。
            long readyDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(600);
            while (alive.get() && System.nanoTime() < readyDeadline) {
                Thread.sleep(50);
            }
            if (!alive.get()) {
                try {
                    socket.abort();
                } catch (RuntimeException ignored) {
                    // 连接可能已关闭
                }
                throw new IllegalStateException("连接 OpenSandbox ACP 桥失败：连接立即关闭");
            }
            listener.attach(socket);
            return new OpenSandboxProcess(socket, stdoutIn, stderrIn, stdoutSink, stderrSink, alive);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("连接 OpenSandbox ACP 桥被中断", e);
        } catch (Exception e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IllegalStateException("连接 OpenSandbox ACP 桥失败：" + cause.getMessage(), e);
        }
    }

    @Override
    public InputStream stdout() {
        return stdout;
    }

    @Override
    public OutputStream stdin() {
        return new OutputStream() {
            @Override
            public synchronized void write(int b) {
                write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public synchronized void write(byte[] b, int off, int len) {
                if (len <= 0) {
                    return;
                }
                for (int i = off; i < off + len; i++) {
                    byte value = b[i];
                    if (value == '\n') {
                        String line = pending.toString(StandardCharsets.UTF_8);
                        pending.reset();
                        send(line);
                    } else if (value != '\r') {
                        pending.write(value);
                    }
                }
            }

            @Override
            public synchronized void flush() {
                if (pending.size() > 0) {
                    String line = pending.toString(StandardCharsets.UTF_8);
                    pending.reset();
                    send(line);
                }
            }
        };
    }

    private void send(String line) {
        if (line.isEmpty() || !alive.get()) {
            return;
        }
        synchronized (sendLock) {
            try {
                if (lastSend != null) {
                    lastSend.get(10, TimeUnit.SECONDS);
                }
                lastSend = webSocket.sendText(line, true);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                alive.set(false);
                abortQuietly();
                closeQuietly();
            } catch (Exception e) {
                alive.set(false);
                abortQuietly();
                closeQuietly();
            }
        }
    }

    private void abortQuietly() {
        try {
            webSocket.abort();
        } catch (RuntimeException ignored) {
            // 连接可能已关闭
        }
    }

    @Override
    public InputStream stderr() {
        return stderr;
    }

    @Override
    public String cwd() {
        return OpenSandboxBackend.CONTAINER_WORKDIR;
    }

    @Override
    public boolean alive() {
        return alive.get();
    }

    @Override
    public void destroy() {
        alive.set(false);
        try {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").toCompletableFuture().get(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // 连接可能已关闭
        }
        try {
            webSocket.abort();
        } catch (RuntimeException ignored) {
            // 忽略
        }
        closeQuietly();
    }

    private void closeQuietly() {
        try {
            stdoutSink.close();
        } catch (IOException ignored) {
            // 已关闭
        }
        try {
            stderrSink.close();
        } catch (IOException ignored) {
            // 已关闭
        }
    }

    private static final class Listener implements WebSocket.Listener {

        private final PipedOutputStream stdoutSink;
        private final PipedOutputStream stderrSink;
        private final AtomicBoolean alive;
        private final StringBuilder text = new StringBuilder();
        private final AtomicReference<WebSocket> socket = new AtomicReference<>();

        private Listener(PipedOutputStream stdoutSink, PipedOutputStream stderrSink, AtomicBoolean alive) {
            this.stdoutSink = stdoutSink;
            this.stderrSink = stderrSink;
            this.alive = alive;
        }

        private void attach(WebSocket webSocket) {
            socket.set(webSocket);
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                deliver(text.toString());
                text.setLength(0);
            }
            webSocket.request(1);
            return null;
        }

        private void deliver(String message) {
            try {
                if (!message.isEmpty() && message.charAt(0) == STDERR_PREFIX) {
                    stderrSink.write((message.substring(1) + "\n").getBytes(StandardCharsets.UTF_8));
                    stderrSink.flush();
                } else {
                    stdoutSink.write((message + "\n").getBytes(StandardCharsets.UTF_8));
                    stdoutSink.flush();
                }
            } catch (IOException e) {
                alive.set(false);
                WebSocket ws = socket.get();
                if (ws != null) {
                    try {
                        ws.abort();
                    } catch (RuntimeException ignored) {
                        // 忽略
                    }
                }
            }
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            alive.set(false);
            closeSinks();
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            alive.set(false);
            closeSinks();
        }

        private void closeSinks() {
            try {
                stdoutSink.close();
            } catch (IOException ignored) {
                // 已关闭
            }
            try {
                stderrSink.close();
            } catch (IOException ignored) {
                // 已关闭
            }
        }
    }
}
