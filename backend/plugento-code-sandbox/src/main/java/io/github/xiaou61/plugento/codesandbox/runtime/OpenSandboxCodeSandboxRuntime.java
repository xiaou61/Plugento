package io.github.xiaou61.plugento.codesandbox.runtime;

import io.github.xiaou61.plugento.codesandbox.config.CodeSandboxProperties;
import io.github.xiaou61.plugento.common.util.Texts;
import io.github.xiaou61.plugento.kernel.api.admin.RunAdminApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OpenSandbox Code Interpreter 可选代码执行后端（ADR-0036 B2，可选；默认仍为本地 Docker）：
 * 每个 (workspaceId, runId) 懒创建并复用一个 OpenSandbox 沙箱 + Python Jupyter 上下文（按 Run 隔离），
 * Run 结束/超时/30 分钟寿命后销毁沙箱；代码经 execd /code/context 与 /code SSE 执行。
 */
public class OpenSandboxCodeSandboxRuntime implements CodeSandboxRuntime {

    private static final Logger log = LoggerFactory.getLogger(OpenSandboxCodeSandboxRuntime.class);
    private static final long MAX_KERNEL_LIFETIME_MS = TimeUnit.MINUTES.toMillis(30);
    private static final long READY_TIMEOUT_MS = 60_000;
    private static final Set<String> ACTIVE_RUN_STATUSES = Set.of("PENDING", "QUEUED", "RUNNING", "WAITING_CONFIRMATION");
    private static final int EXECD_PORT = 44772;
    private static final ExecutorService READERS = Executors.newVirtualThreadPerTaskExecutor();

    private final CodeSandboxProperties properties;
    private final RunAdminApi runAdminApi;
    private final OpenSandboxClient client;
    private final Map<String, RemoteKernel> kernels = new ConcurrentHashMap<>();
    private final ScheduledExecutorService reaper;
    private volatile boolean closed;

    public OpenSandboxCodeSandboxRuntime(CodeSandboxProperties properties, RunAdminApi runAdminApi) {
        this.properties = properties;
        this.runAdminApi = runAdminApi;
        this.client = new OpenSandboxClient(properties.opensandboxUrl(), properties.opensandboxApiKey());
        this.reaper = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "code-sandbox-opensandbox-reaper");
            thread.setDaemon(true);
            return thread;
        });
        this.reaper.scheduleWithFixedDelay(this::reapSafely, 5, 5, TimeUnit.SECONDS);
    }

    @Override
    public ExecutionResult execute(ExecutionRequest request) {
        if (closed) {
            throw new IllegalStateException("OpenSandbox 代码执行运行时已关闭");
        }
        if (properties.opensandboxUrl().isBlank()) {
            throw new IllegalStateException("OpenSandbox 代码执行运行时需要配置 PLUGENTO_CODE_SANDBOX_OPENSANDBOX_URL");
        }
        String key = request.workspaceId() + ":" + request.runId();
        while (true) {
            RemoteKernel active = kernelFor(key, request);
            // 同一个 Run 的多次 python_run 串行执行（Jupyter 上下文是单执行槽，并发 /code 会 busy）。
            synchronized (active) {
                if (kernels.get(key) != active) {
                    continue; // 等待期间被回收/销毁，重新获取或创建
                }
                active.inFlight = true;
                active.lastUsedAt = System.currentTimeMillis();
                try {
                    Future<OpenSandboxClient.RunCode> future = READERS.submit(() -> client.runCode(active.execd,
                            active.contextId, request.code(), request.maxOutputChars()));
                    try {
                        OpenSandboxClient.RunCode result = future.get(request.timeoutSeconds(), TimeUnit.SECONDS);
                        active.lastUsedAt = System.currentTimeMillis();
                        return toExecutionResult(result, request.maxOutputChars());
                    } catch (TimeoutException e) {
                        future.cancel(true);
                        destroyKernel(key, active);
                        return new ExecutionResult("", "", "TimeoutError",
                                "代码执行超时（" + request.timeoutSeconds() + " 秒），执行环境已重置", true, false, false);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        future.cancel(true);
                        destroyKernel(key, active);
                        throw new IllegalStateException("代码执行被中断", e);
                    } catch (ExecutionException e) {
                        destroyKernel(key, active);
                        Throwable cause = e.getCause() == null ? e : e.getCause();
                        if (cause instanceof RuntimeException runtimeException) {
                            throw runtimeException;
                        }
                        throw new IllegalStateException("OpenSandbox 代码执行失败：" + cause.getMessage(), cause);
                    }
                } finally {
                    active.inFlight = false;
                }
            }
        }
    }

    private RemoteKernel kernelFor(String key, ExecutionRequest request) {
        RemoteKernel kernel = kernels.get(key);
        if (kernel != null) {
            return kernel;
        }
        synchronized (kernels) {
            kernel = kernels.get(key);
            if (kernel == null) {
                kernel = startKernel(request);
                kernels.put(key, kernel);
            }
            return kernel;
        }
    }

    @Override
    public void close() {
        closed = true;
        reaper.shutdownNow();
        for (Map.Entry<String, RemoteKernel> entry : kernels.entrySet()) {
            destroyKernel(entry.getKey(), entry.getValue());
        }
        kernels.clear();
    }

    private RemoteKernel startKernel(ExecutionRequest request) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "plugento");
        metadata.put("kind", "code-sandbox");
        metadata.put("plugentoWorkspaceId", String.valueOf(request.workspaceId()));
        metadata.put("plugentoRunId", String.valueOf(request.runId()));
        // 必须显式传镜像默认 entrypoint：OpenSandbox 要求带 image 时提供 entrypoint；
        // code-interpreter 的脚本会启动 Jupyter（execd /code/* 依赖它），不能换成 sleep。
        String sandboxId = client.createSandbox(properties.opensandboxImage(),
                List.of("/opt/code-interpreter/code-interpreter.sh"), metadata, properties.opensandboxTimeoutSeconds(),
                properties.opensandboxCpu(), properties.opensandboxMemory());
        try {
            waitRunning(sandboxId);
            OpenSandboxClient.Endpoint execd = client.endpoint(sandboxId, EXECD_PORT);
            String contextId = createContextWhenReady(execd);
            return new RemoteKernel(request.workspaceId(), request.runId(), sandboxId, execd, contextId);
        } catch (RuntimeException e) {
            try {
                client.deleteSandbox(sandboxId);
            } catch (RuntimeException ignored) {
                // TTL 兜底回收
            }
            throw e;
        }
    }

    /** 沙箱 Running 时镜像内 code-interpreter 入口可能仍在启动 Jupyter，临时失败/超时继续重试。 */
    private String createContextWhenReady(OpenSandboxClient.Endpoint execd) {
        long deadline = System.currentTimeMillis() + READY_TIMEOUT_MS;
        RuntimeException last = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                return client.createContext(execd, "python");
            } catch (RuntimeException e) {
                if (!transientContextFailure(e)) {
                    throw e;
                }
                last = e;
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("等待 OpenSandbox 代码上下文就绪被中断", ie);
                }
            }
        }
        throw last != null ? last : new IllegalStateException("OpenSandbox 代码上下文启动超时");
    }

    private static boolean transientContextFailure(RuntimeException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.net.http.HttpTimeoutException || t instanceof java.io.IOException) {
                return true;
            }
        }
        String message = e.getMessage();
        return message != null && (message.contains("HTTP 5") || message.contains("HTTP 429"));
    }

    private void waitRunning(String sandboxId) {
        long deadline = System.currentTimeMillis() + READY_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            var status = client.getSandbox(sandboxId).path("status");
            String state = status.path("state").asText("");
            if ("Running".equalsIgnoreCase(state)) {
                return;
            }
            if ("Failed".equalsIgnoreCase(state) || "Terminated".equalsIgnoreCase(state)
                    || "Stopping".equalsIgnoreCase(state)) {
                String reason = status.path("reason").asText("");
                String message = status.path("message").asText("");
                throw new IllegalStateException("OpenSandbox 代码沙箱启动失败：" + (reason + " " + message).trim());
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待 OpenSandbox 代码沙箱就绪被中断", e);
            }
        }
        throw new IllegalStateException("OpenSandbox 代码沙箱启动超时（" + (READY_TIMEOUT_MS / 1000) + " 秒）");
    }

    private static ExecutionResult toExecutionResult(OpenSandboxClient.RunCode result, int limit) {
        String rawStdout = result.stdout() == null ? "" : result.stdout();
        String rawStderr = result.stderr() == null ? "" : result.stderr();
        boolean stdoutTruncated = rawStdout.length() > limit;
        boolean stderrTruncated = rawStderr.length() > limit;
        return new ExecutionResult(
                stdoutTruncated ? Texts.truncate(rawStdout, limit) : rawStdout,
                stderrTruncated ? Texts.truncate(rawStderr, limit) : rawStderr,
                result.errorType(), result.errorMessage(), false, stdoutTruncated, stderrTruncated);
    }

    private void reapSafely() {
        try {
            long now = System.currentTimeMillis();
            for (Map.Entry<String, RemoteKernel> entry : kernels.entrySet()) {
                RemoteKernel kernel = entry.getValue();
                synchronized (kernel) {
                    if (kernels.get(entry.getKey()) != kernel || kernel.inFlight) {
                        continue;
                    }
                    boolean remove = now - kernel.createdAt > MAX_KERNEL_LIFETIME_MS;
                    if (!remove && runAdminApi != null
                            && !isRunActive(kernel.workspaceId, kernel.runId, now, kernel.lastUsedAt)) {
                        remove = true;
                    }
                    if (remove) {
                        destroyKernel(entry.getKey(), kernel);
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("清理 OpenSandbox 代码沙箱失败：{}", e.getMessage());
        }
    }

    private boolean isRunActive(long workspaceId, long runId, long now, long lastUsedAt) {
        try {
            for (RunAdminApi.RunAdminView run : runAdminApi.list(workspaceId, null, null, PageQuery.of(1, 100)).items()) {
                if (run.id() == runId) {
                    return ACTIVE_RUN_STATUSES.contains(run.status());
                }
            }
            return now - lastUsedAt < 30_000;
        } catch (RuntimeException e) {
            return true;
        }
    }

    private void destroyKernel(String key, RemoteKernel kernel) {
        if (!kernels.remove(key, kernel)) {
            return;
        }
        try {
            client.deleteSandbox(kernel.sandboxId);
        } catch (RuntimeException e) {
            log.warn("销毁 OpenSandbox 代码沙箱失败（{}）：{}", kernel.sandboxId, e.getMessage());
        }
    }

    private static final class RemoteKernel {

        private final long workspaceId;
        private final long runId;
        private final String sandboxId;
        private final OpenSandboxClient.Endpoint execd;
        private final String contextId;
        private final long createdAt = System.currentTimeMillis();
        private volatile long lastUsedAt = System.currentTimeMillis();
        private volatile boolean inFlight;

        private RemoteKernel(long workspaceId, long runId, String sandboxId, OpenSandboxClient.Endpoint execd,
                String contextId) {
            this.workspaceId = workspaceId;
            this.runId = runId;
            this.sandboxId = sandboxId;
            this.execd = execd;
            this.contextId = contextId;
        }
    }
}
