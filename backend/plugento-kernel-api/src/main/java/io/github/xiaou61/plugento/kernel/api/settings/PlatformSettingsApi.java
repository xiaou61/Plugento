package io.github.xiaou61.plugento.kernel.api.settings;

import java.util.List;
import java.util.Map;

/**
 * 平台运行设置端口：功能开关与运行参数由管理端配置并持久化到 workspace_settings，
 * 读取时按「管理端覆盖 > 环境变量/代码默认值」解析，修改即时生效。
 */
public interface PlatformSettingsApi {

    record SettingItemView(String key, String label, String description, String type, Object value,
            Object defaultValue, boolean overridden, Integer min, Integer max) {}

    record SettingGroupView(String key, String title, String description, List<SettingItemView> items) {}

    record SettingsView(List<SettingGroupView> groups) {}

    /** 模块功能开关：未声明开关的模块默认启用；声明了开关的按设置值决定。 */
    boolean isFeatureEnabled(long workspaceId, String moduleId);

    boolean getBoolean(long workspaceId, String key);

    int getInt(long workspaceId, String key);

    /** 一次读取该工作区全部设置项的生效值（仅查一次库），供单请求内多处读取复用。 */
    Map<String, Object> effectiveValues(long workspaceId);

    SettingsView getSettings(long workspaceId);

    SettingsView updateSettings(long workspaceId, Map<String, Object> values);

    SettingsView resetSettings(long workspaceId, List<String> keys);
}
