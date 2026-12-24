package io.github.xiaou61.plugento.codesandbox.runtime;

import io.github.xiaou61.plugento.codesandbox.config.CodeSandboxProperties;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.Texts;
import io.github.xiaou61.plugento.kernel.api.admin.RunAdminApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import jakarta.annotation.PreDestroy;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 本地 Docker 代码执行后端：每个 Run 起一个隔离容器（无网络、无宿主挂载、cap-drop ALL），
 * 容器内常驻一个 Python 执行循环进程，同 Run 内多次 python_run 共享变量；Run 结束/超时后销毁容器。
 */
@Component
public class DockerCodeSandboxRuntime implements CodeSandboxRuntime {

    private static final Logger log = LoggerFactory.getLogger(DockerCodeSandboxRuntime.class);

    static final String CONTAINER_WORKDIR = "/workspace";
    private static final String CONTAINER_PREFIX = "plugento-code-";
    private static final long MAX_KERNEL_LIFETIME_MS = TimeUnit.MINUTES.toMillis(30);
    private static final Set<String> ACTIVE_RUN_STATUSES = Set.of("PENDING", "QUEUED", "RUNNING", "WAITING_CONFIRMATION");
    private static final ExecutorService READERS = Executors.newVirtualThreadPerTaskExecutor();

    private static final String KERNEL_SCRIPT = """
            import sys, json, io, contextlib
            class Cap(io.StringIO):
                def __init__(self, limit):
                    super().__init__(); self.limit = limit; self.truncated = False
                def write(self, s):
                    if self.truncated: return len(s)
                    remain = self.limit - self.tell()
                    if remain <= 0: self.truncated = True; return len(s)
                    if len(s) > remain:
                        super().write(s[:remain]); self.truncated = True; return len(s)
                    return super().write(s)
            scope = {'__name__': '__main__'}
            def safe_input(*args, **kwargs):
                raise RuntimeError('交互式输入不可用，请把数据直接写在代码里')
            scope['input'] = safe_input
            for line in sys.stdin:
                line = line.strip()
                if not line: continue
                try: req = json.loads(line)
                except Exception: continue
                limit = int(req.get('maxOutputChars') or 20000)
                out = Cap(limit); err = Cap(limit)
                error = None
                try:
                    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                        exec(compile(req.get('code', ''), '<python_run>', 'exec'), scope, scope)
                except BaseException as e:
                    error = {'type': type(e).__name__, 'message': str(e)}
                resp = {'id': req.get('id'), 'stdout': out.getvalue(), 'stderr': err.getvalue(),
                        'stdoutTruncated': out.truncated, 'stderrTruncated': err.truncated, 'error': error}
                sys.stdout.write(json.dumps(resp, ensure_ascii=False) + '\\n')
                sys.stdout.flush()
            """;

    private final CodeSandboxProperties properties;
    private final RunAdminApi runAdminApi;
    private final Map<String, RunKernel> kernels = new ConcurrentHashMap<>();
    private final ScheduledExecutorService reaper;

    public DockerCodeSandboxRuntime(CodeSandboxProperties properties, RunAdminApi runAdminApi) {
        this.properties = properties;
        this.runAdminApi = runAdminApi;
        this.reaper = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "code-sandbox-reaper");
            thread.setDaemon(true);
            return thread;
        });
        this.reaper.scheduleWithFixedDelay(this::reapSafely, 5, 5, TimeUnit.SECONDS);
    }

    @Override
    public ExecutionResult execute(ExecutionRequest request) {
        String key = request.workspaceId() + ":" + request.runId();
        RunKernel kernel = kernels.get(key);
        if (kernel == null) {
            synchronized (kernels) {
                kernel = kernels.get(key);
                if (kernel == null) {
                    kernel = startKernel(request);
                    kernels.put(key, kernel);
                }
            }
        }
        try {
            return kernel.execute(request);
        } finally {
            if (!kernel.alive()) {
                kernels.remove(key, kernel);
            }
        }
    }

    @PreDestroy
    @Override
    public void close() {
        reaper.shutdownNow();
        for (RunKernel kernel : kernels.values()) {
            kernel.destroy();
        }
        kernels.clear();
    }

    private RunKernel startKernel(ExecutionRequest request) {
        String containerName = CONTAINER_PREFIX + request.runId();
        List<String> args = buildRunCommand(properties, containerName);
        ProcessBuilder builder = new ProcessBuilder(args);
        builder.redirectErrorStream(false);
        Map<String, String> processEnv = builder.environment();
        processEnv.clear();
        String path = System.getenv("PATH");
        String home = System.getenv("HOME");
        if (path != null) {
            processEnv.put("PATH", path);
        }
        if (home != null) {
            processEnv.put("HOME", home);
        }
        try {
            return new RunKernel(request.workspaceId(), request.runId(), builder.start(), containerName,
                    properties.dockerCommand());
        } catch (IOException e) {
            throw new IllegalStateException("无法启动代码执行容器：" + e.getMessage(), e);
        }
    }

    /** 组装 docker run 参数（包级可见便于单测断言隔离参数）。 */
    static List<String> buildRunCommand(CodeSandboxProperties properties, String containerName) {
        List<String> args = new ArrayList<>();
        args.add(properties.dockerCommand());
        args.add("run");
        args.add("--rm");
        args.add("-i");
        args.add("--name");
        args.add(containerName);
        args.add("--workdir");
        args.add(CONTAINER_WORKDIR);
        args.add("--network");
        args.add(properties.dockerNetwork());
        args.add("--cpus");
        args.add("1");
        args.add("--memory");
        args.add("512m");
        args.add("--pids-limit");
        args.add("128");
        args.add("--cap-drop");
        args.add("ALL");
        args.add("--security-opt");
        args.add("no-new-privileges");
        args.add("--tmpfs");
        args.add("/tmp:rw,size=64m");
        args.add("--tmpfs");
        args.add(CONTAINER_WORKDIR + ":rw,size=64m");
        args.add(properties.dockerImage());
        args.add("python3");
        args.add("-u");
        args.add("-c");
        args.add(KERNEL_SCRIPT);
        return args;
    }

    private void reapSafely() {
        try {
            long now = System.currentTimeMillis();
            for (Map.Entry<String, RunKernel> entry : kernels.entrySet()) {
                RunKernel kernel = entry.getValue();
                boolean remove = !kernel.alive() || now - kernel.createdAt > MAX_KERNEL_LIFETIME_MS;
                if (!remove && runAdminApi != null
                        && !isRunActive(kernel.workspaceId, kernel.runId, now, kernel.lastUsedAt)) {
                    remove = true;
                }
                if (remove && kernels.remove(entry.getKey(), kernel)) {
                    kernel.destroy();
                }
            }
        } catch (RuntimeException e) {
            log.warn("清理代码执行容器失败：{}", e.getMessage());
        }
    }

    private boolean isRunActive(long workspaceId, long runId, long now, long lastUsedAt) {
        try {
            for (RunAdminApi.RunAdminView run : runAdminApi.list(workspaceId, null, null, PageQuery.of(1, 100)).items()) {
                if (run.id() == runId) {
                    return ACTIVE_RUN_STATUSES.contains(run.status());
                }
            }
            // 列表页未覆盖该 Run 时给 30 秒宽限，避免误杀刚结束或超长列表里的活跃 Run
            return now - lastUsedAt < 30_000;
        } catch (RuntimeException e) {
            return true;
        }
    }

    private final class RunKernel {

        private final long workspaceId;
        private final long runId;
        private final Process process;
        private final String containerName;
        private final String dockerCommand;
        private final BufferedWriter writer;
        private final BufferedReader reader;
        private final StringBuilder stderrTail = new StringBuilder();
        private final long createdAt = System.currentTimeMillis();
        private volatile long lastUsedAt = System.currentTimeMillis();

        private RunKernel(long workspaceId, long runId, Process process, String containerName, String dockerCommand) {
            this.workspaceId = workspaceId;
            this.runId = runId;
            this.process = process;
            this.containerName = containerName;
            this.dockerCommand = dockerCommand;
            this.writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            this.reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            Thread.ofVirtual().name("code-sandbox-stderr-" + runId).start(this::readStderr);
        }

        private synchronized ExecutionResult execute(ExecutionRequest request) {
            if (!process.isAlive()) {
                throw new IllegalStateException("代码执行容器已退出" + stderrSuffix());
            }
            String requestId = UUID.randomUUID().toString();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", requestId);
            payload.put("code", request.code());
            payload.put("maxOutputChars", request.maxOutputChars());
            try {
                writer.write(Json.stringify(payload));
                writer.write('\n');
                writer.flush();
            } catch (IOException e) {
                destroy();
                throw new IllegalStateException("写入代码执行容器失败" + stderrSuffix(), e);
            }
            Future<String> response = READERS.submit(() -> readResponse(requestId));
            try {
                String line = response.get(request.timeoutSeconds(), TimeUnit.SECONDS);
                lastUsedAt = System.currentTimeMillis();
                return parseResponse(line);
            } catch (TimeoutException e) {
                response.cancel(true);
                destroy();
                return new ExecutionResult("", "", "TimeoutError",
                        "代码执行超时（" + request.timeoutSeconds() + " 秒），执行环境已重置", true, false, false);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                destroy();
                throw new IllegalStateException("代码执行被中断", e);
            } catch (ExecutionException e) {
                destroy();
                Throwable cause = e.getCause() == null ? e : e.getCause();
                throw new IllegalStateException("代码执行容器异常退出" + stderrSuffix(), cause);
            }
        }

        private String readResponse(String expectedId) throws IOException {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    JsonNode node = Json.mapper().readTree(line);
                    if (expectedId.equals(node.path("id").asText())) {
                        return line;
                    }
                } catch (RuntimeException ignored) {
                    // 非协议输出忽略
                }
            }
            throw new IOException("代码执行进程已退出" + stderrSuffix());
        }

        private ExecutionResult parseResponse(String line) {
            JsonNode node;
            try {
                node = Json.mapper().readTree(line);
            } catch (RuntimeException e) {
                throw new IllegalStateException("代码执行返回无法解析", e);
            }
            JsonNode error = node.path("error");
            String errorType = null;
            String errorMessage = null;
            if (error != null && !error.isNull() && !error.isMissingNode()) {
                errorType = error.path("type").asText("Error");
                errorMessage = error.path("message").asText("");
            }
            return new ExecutionResult(
                    node.path("stdout").asText(""),
                    node.path("stderr").asText(""),
                    errorType, errorMessage, false,
                    node.path("stdoutTruncated").asBoolean(false),
                    node.path("stderrTruncated").asBoolean(false));
        }

        private void readStderr() {
            try (BufferedReader err = new BufferedReader(
                    new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = err.readLine()) != null) {
                    log.debug("[code-sandbox:{}] {}", runId, line);
                    synchronized (stderrTail) {
                        stderrTail.append(line).append('\n');
                        if (stderrTail.length() > 2000) {
                            stderrTail.delete(0, stderrTail.length() - 2000);
                        }
                    }
                }
            } catch (IOException ignored) {
                // 进程结束
            }
        }

        private String stderrSuffix() {
            synchronized (stderrTail) {
                String tail = Texts.truncate(stderrTail.toString().strip(), 500);
                return tail.isBlank() ? "" : "：" + tail;
            }
        }

        private boolean alive() {
            return process.isAlive();
        }

        private synchronized void destroy() {
            try {
                writer.close();
            } catch (IOException | RuntimeException ignored) {
                // 流可能已关闭
            }
            try {
                process.toHandle().descendants().forEach(handle -> {
                    try {
                        handle.destroyForcibly();
                    } catch (RuntimeException ignored) {
                        // 子进程可能已退出
                    }
                });
            } catch (RuntimeException ignored) {
                // 无法枚举子进程时退化为只销毁顶层进程
            }
            try {
                process.destroy();
            } catch (RuntimeException ignored) {
                // 进程可能已退出
            }
            try {
                Process rm = new ProcessBuilder(dockerCommand, "rm", "-f", containerName)
                        .redirectErrorStream(true).start();
                if (!rm.waitFor(3, TimeUnit.SECONDS)) {
                    rm.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException ignored) {
                // 容器可能已随 --rm 清理
            }
        }
    }
}
