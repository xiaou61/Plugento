package io.github.xiaou61.plugento.kernel.api.module;

/** 可选模块能力目录端口：Web 层只依赖该端口读取已启用模块能力。 */
public interface ModuleCatalog {

    /** 全部已装配模块（不做工作区开关过滤，用于启动校验与内部判断）。 */
    CapabilitiesView view();

    /** 指定工作区当前生效的能力清单（按功能开关过滤）。 */
    CapabilitiesView viewFor(long workspaceId);

    boolean hasCapability(String capability);
}
