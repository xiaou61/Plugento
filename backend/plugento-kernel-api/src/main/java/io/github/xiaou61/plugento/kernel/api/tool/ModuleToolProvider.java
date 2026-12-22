package io.github.xiaou61.plugento.kernel.api.tool;

import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;

/**
 * 可选平台模块贡献的内置工具提供者：由装配层注册到 ToolRegistry，
 * 工具在模块功能开关关闭的工作区不可见/不可调用；默认不占插件授权范围（由模块自身配置控制）。
 */
public interface ModuleToolProvider extends ToolProvider {

    String extensionId();

    TrustLevel trustLevel();

    /** 当前工作区是否可用（通常跟随模块运行时开关）。 */
    default boolean available(long workspaceId) {
        return true;
    }

    /** 是否仍需 Agent 的 pluginKeys 授权（默认需要；模块自带作用域时可关闭）。 */
    default boolean requiresPluginGrant() {
        return true;
    }
}
