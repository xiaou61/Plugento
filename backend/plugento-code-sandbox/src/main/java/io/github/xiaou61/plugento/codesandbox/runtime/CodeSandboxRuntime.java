package io.github.xiaou61.plugento.codesandbox.runtime;

/** 代码执行运行时后端：按 (workspaceId, runId) 复用同一执行环境，Run 结束/超时后回收。 */
public interface CodeSandboxRuntime {

    record ExecutionRequest(long workspaceId, long sessionId, long runId, String code, int timeoutSeconds,
            int maxOutputChars) {}

    record ExecutionResult(String stdout, String stderr, String errorType, String errorMessage,
            boolean timedOut, boolean stdoutTruncated, boolean stderrTruncated) {}

    ExecutionResult execute(ExecutionRequest request);

    /** 关闭所有执行环境（应用停止时调用）。 */
    default void close() {}
}
