package io.github.xiaou61.plugento.kernel.event;

/** Run 到达终态（COMPLETED / FAILED / CANCELLED）时发布的进程内事件（出站 Webhook 等订阅方使用）。 */
public record RunTerminalEvent(long workspaceId, long sessionId, long runId, String status, String errorCode) {}
