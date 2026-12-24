package io.github.xiaou61.plugento.external.sandbox;

/** 外部 Agent 沙箱后端：LOCAL / DOCKER 等执行方式的统一契约。 */
public interface SandboxBackend {

    /** 后端标识，与 agent_runtimes.sandbox_mode 对应（大写）。 */
    String id();

    /** 当前部署是否可用；默认可用。 */
    default boolean available() {
        return true;
    }

    /** 为一次 Run 打开沙箱会话（准备会话目录或远程沙箱资源）。 */
    SandboxSession open(SandboxSpec spec);

    /** 会话删除时清理该后端持有的会话数据；默认无持久数据。 */
    default void deleteSessionData(long workspaceId, long sessionId) {}
}
