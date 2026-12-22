package io.github.xiaou61.plugento.kernel.api.common;

/** 公共入口触发限流时抛出（由 Web 层映射为 HTTP 429）。 */
public class RateLimitExceededException extends RuntimeException {

    public RateLimitExceededException(String message) {
        super(message);
    }
}
