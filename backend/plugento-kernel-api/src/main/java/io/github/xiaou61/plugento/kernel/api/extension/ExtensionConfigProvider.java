package io.github.xiaou61.plugento.kernel.api.extension;

import java.util.Map;

/** 扩展配置解析契约：把扩展已保存的配置（含解密后的密钥）转换为注入插件进程的环境变量。 */
public interface ExtensionConfigProvider {

    /** 兼容单参数调用：按扩展当前生效配置解析环境变量（键已带 {@code PLUGENTO_CONFIG_} 前缀）。 */
    Map<String, String> configEnv(String extensionId);

    /**
     * 按指定工作区解析环境变量。按工作区隔离的插件只读取该工作区安装的配置；
     * 全局共享插件只读取全局配置，与 workspaceId 无关；workspaceId 为 null 时只返回清单默认值。
     */
    default Map<String, String> configEnv(String extensionId, Long workspaceId) {
        return configEnv(extensionId);
    }

    /** 该扩展是否按工作区隔离运行（默认 true，全局共享返回 false）。 */
    default boolean workspaceIsolated(String extensionId) {
        return true;
    }
}
