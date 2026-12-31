package io.github.xiaou61.plugento.kernel.api.a2a;

/**
 * 调用已登记远程 A2A Agent 的客户端端口（工作流「A2A Agent」步骤使用，ADR-0099）。
 * 状态取 A2A TaskState 去掉前缀后的短名：SUBMITTED / WORKING / COMPLETED / FAILED / CANCELED /
 * INPUT_REQUIRED / AUTH_REQUIRED / REJECTED；无 taskId 表示对端直接返回 Message。
 */
public interface A2aClientApi {

    record RemoteTaskHandle(String taskId, String state, String outputText, String errorMessage) {}

    record RemoteTaskState(String state, String outputText, String errorMessage, boolean terminal) {}

    /** 校验远程 Agent 存在且启用（工作流保存步骤时校验）；不满足抛 IllegalArgumentException。 */
    void requireEnabledRemoteAgent(long workspaceId, long remoteAgentId, String prefix);

    /** 向远程 Agent 发送消息（returnImmediately=true），返回初始任务状态或直接消息。 */
    RemoteTaskHandle startTask(long workspaceId, long userId, long remoteAgentId, String text);

    /** 查询远程任务当前状态与输出。 */
    RemoteTaskState getTask(long workspaceId, long userId, long remoteAgentId, String taskId);

    /** 尽力取消远程任务（失败忽略，不抛异常）。 */
    void cancelTask(long workspaceId, long userId, long remoteAgentId, String taskId);
}
