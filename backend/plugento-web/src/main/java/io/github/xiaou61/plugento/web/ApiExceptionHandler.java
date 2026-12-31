package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.UnauthenticatedException;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aException;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.QuotaExceededException;
import io.github.xiaou61.plugento.kernel.api.common.RateLimitExceededException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    /**
     * A2A 协议错误：google.rpc.Status 形状 {error:{code,status,message,details:[ErrorInfo]}}，
     * 映射规则见 A2A v1.0 §5.4 / §11.6（ADR-0099）。
     */
    @ExceptionHandler(A2aException.class)
    public ResponseEntity<Map<String, Object>> a2aError(A2aException e) {
        int status = e.httpStatus() <= 0 ? 500 : e.httpStatus();
        String rpcStatus = switch (status) {
            case 400 -> switch (e.reason() == null ? "" : e.reason()) {
                case "TASK_NOT_CANCELABLE", "UNSUPPORTED_OPERATION", "VERSION_NOT_SUPPORTED" -> "FAILED_PRECONDITION";
                default -> "INVALID_ARGUMENT";
            };
            case 401 -> "UNAUTHENTICATED";
            case 403 -> "PERMISSION_DENIED";
            case 404 -> "NOT_FOUND";
            case 409 -> "ABORTED";
            case 429 -> "RESOURCE_EXHAUSTED";
            case 503 -> "UNAVAILABLE";
            default -> status >= 500 ? "INTERNAL" : "INVALID_ARGUMENT";
        };
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", status);
        error.put("status", rpcStatus);
        error.put("message", e.getMessage() == null ? "A2A 请求失败" : e.getMessage());
        if (e.reason() != null && !e.reason().isBlank()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("@type", "type.googleapis.com/google.rpc.ErrorInfo");
            detail.put("reason", e.reason());
            detail.put("domain", "a2a-protocol.org");
            error.put("details", List.of(detail));
        }
        return ResponseEntity.status(status)
                .contentType(MediaType.parseMediaType("application/a2a+json"))
                .body(Map.of("error", error));
    }

    @ExceptionHandler(UnauthenticatedException.class)
    public ResponseEntity<Map<String, String>> unauthenticated(UnauthenticatedException e) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("error", e.getMessage() == null ? "未登录" : e.getMessage()));
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<Map<String, String>> tooManyRequests(RateLimitExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("error", e.getMessage() == null ? "请求过于频繁" : e.getMessage()));
    }

    @ExceptionHandler(QuotaExceededException.class)
    public ResponseEntity<Map<String, String>> quotaExceeded(QuotaExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("error", e.getMessage() == null ? "Token 限额已用尽" : e.getMessage()));
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<Map<String, String>> notFound(NotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("error", e.getMessage() == null ? "资源不存在" : e.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, String>> forbidden(AccessDeniedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("error", e.getMessage() == null ? "无权限" : e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("error", e.getMessage() == null ? "请求不合法" : e.getMessage()));
    }
}
