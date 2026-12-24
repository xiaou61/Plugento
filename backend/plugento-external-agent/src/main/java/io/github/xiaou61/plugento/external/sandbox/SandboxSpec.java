package io.github.xiaou61.plugento.external.sandbox;

/** 打开一次外部 Agent 沙箱会话所需的参数。 */
public record SandboxSpec(long workspaceId, long sessionId, long runId, String image) {}
