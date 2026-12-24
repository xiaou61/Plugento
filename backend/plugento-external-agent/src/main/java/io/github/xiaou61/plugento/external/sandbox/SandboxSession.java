package io.github.xiaou61.plugento.external.sandbox;

import java.util.List;
import java.util.Map;

/** 一次外部 Agent Run 使用的沙箱会话：负责工作区文件与进程启动。 */
public interface SandboxSession {

    /** 写入会话工作区内的附件文件；文件名由调用方保证为单层文件名。 */
    void writeFile(String name, byte[] content);

    /** 启动外部 Agent 进程（本地进程或容器），返回可流式读写的句柄。 */
    SandboxProcess start(List<String> command, Map<String, String> env);
}
