package io.github.xiaou61.plugento.kernel.api.chat;

/** 对会话内 Run 的操作类型：VIEW 任意成员可做；CONFIRM/CANCEL 需本人发起（Participant+）或 Editor+。 */
public enum RunOperation {
    VIEW,
    CONFIRM,
    CANCEL
}
