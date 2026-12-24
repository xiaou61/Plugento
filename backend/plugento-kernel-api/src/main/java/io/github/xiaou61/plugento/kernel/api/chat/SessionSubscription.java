package io.github.xiaou61.plugento.kernel.api.chat;

/** 会话事件流订阅句柄：调用方关闭连接时释放（断开即离开在场）。 */
@FunctionalInterface
public interface SessionSubscription {

    void close();
}
