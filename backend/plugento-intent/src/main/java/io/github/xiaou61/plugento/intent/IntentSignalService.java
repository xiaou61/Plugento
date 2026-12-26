package io.github.xiaou61.plugento.intent;

import io.github.xiaou61.plugento.common.util.Errors;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 意图信号识别：用默认 LlmProfile 经 ModelGateway（runId=null 辅助调用，不记 usage）输出严格 JSON。
 * 解析失败/超时/异常回退 ok=false，不阻塞 Run；输入只取最新用户消息（截断 ≤1000 字符）。
 */
@Service
public class IntentSignalService implements DisposableBean {

    public static final String RECOGNIZER = "llm-default";
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    private static final Logger log = LoggerFactory.getLogger(IntentSignalService.class);

    private final ModelGateway modelGateway;
    private final Duration timeout;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    public IntentSignalService(ModelGateway modelGateway) {
        this(modelGateway, DEFAULT_TIMEOUT);
    }

    IntentSignalService(ModelGateway modelGateway, Duration timeout) {
        this.modelGateway = modelGateway;
        this.timeout = timeout;
    }

    public IntentSignal recognize(long workspaceId, String query) {
        long started = System.nanoTime();
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.length() < 2) {
            return IntentSignal.fallback(RECOGNIZER, elapsedMs(started), "empty-query");
        }
        String input = truncate(trimmed, IntentSignalPrompt.MAX_QUERY_CHARS);
        Future<String> future = null;
        try {
            future = executor.submit(() -> complete(workspaceId, input));
            String raw = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return IntentSignalPrompt.parse(raw, RECOGNIZER, elapsedMs(started));
        } catch (TimeoutException e) {
            if (future != null) {
                future.cancel(true);
            }
            log.warn("意图识别超时（{}ms），回退 ok=false", timeout.toMillis());
            return IntentSignal.fallback(RECOGNIZER, elapsedMs(started), "timeout");
        } catch (InterruptedException e) {
            if (future != null) {
                future.cancel(true);
            }
            Thread.currentThread().interrupt();
            return IntentSignal.fallback(RECOGNIZER, elapsedMs(started), "interrupted");
        } catch (Exception e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.warn("意图识别失败，回退 ok=false：{}", Errors.message(cause, 200));
            return IntentSignal.fallback(RECOGNIZER, elapsedMs(started), "error: " + Errors.message(cause, 200));
        }
    }

    private String complete(long workspaceId, String query) {
        StringBuilder out = new StringBuilder();
        modelGateway.stream(new ModelRequest(null, String.valueOf(workspaceId), null,
                List.of(new ChatMessage("system", IntentSignalPrompt.SYSTEM_PROMPT),
                        new ChatMessage("user", query)), List.of()),
                chunk -> {
                    if (chunk.textDelta() != null) {
                        out.append(chunk.textDelta());
                    }
                });
        return out.toString().trim();
    }

    private static long elapsedMs(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }
}
