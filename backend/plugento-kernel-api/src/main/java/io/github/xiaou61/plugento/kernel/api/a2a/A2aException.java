package io.github.xiaou61.plugento.kernel.api.a2a;

/**
 * A2A 协议错误：携带 HTTP 状态码与 A2A ErrorInfo reason（如 TASK_NOT_FOUND / TASK_NOT_CANCELABLE /
 * UNSUPPORTED_OPERATION / CONTENT_TYPE_NOT_SUPPORTED / VERSION_NOT_SUPPORTED），由 Web 层映射为
 * google.rpc.Status 形状的错误响应（ADR-0099）。
 */
public class A2aException extends RuntimeException {

    private final int httpStatus;
    private final String reason;

    public A2aException(int httpStatus, String reason, String message) {
        super(message);
        this.httpStatus = httpStatus;
        this.reason = reason;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String reason() {
        return reason;
    }
}
