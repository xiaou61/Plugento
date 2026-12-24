package io.github.xiaou61.plugento.external.sandbox;

import java.io.InputStream;
import java.io.OutputStream;

/** 已启动的外部 Agent 执行句柄（抽象本地进程与 docker run 客户端）。 */
public interface SandboxProcess {

    InputStream stdout();

    OutputStream stdin();

    InputStream stderr();

    /** 外部 Agent 看到的当前工作目录。 */
    String cwd();

    boolean alive();

    /** 终止进程或容器（尽力清理，不抛异常）。 */
    void destroy();
}
