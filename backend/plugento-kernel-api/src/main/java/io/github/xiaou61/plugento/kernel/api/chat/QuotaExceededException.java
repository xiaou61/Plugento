package io.github.xiaou61.plugento.kernel.api.chat;

/** Agent 的 Token 限额已用尽时抛出（由 Web 层映射为 HTTP 429）。 */
public class QuotaExceededException extends RuntimeException {

    public QuotaExceededException(String message) {
        super(message);
    }
}
