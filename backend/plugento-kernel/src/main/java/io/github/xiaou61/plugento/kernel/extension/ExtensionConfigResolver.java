package io.github.xiaou61.plugento.kernel.extension;

import io.github.xiaou61.plugento.kernel.api.admin.ExtensionAdminApi.ExtensionConfigField;
import io.github.xiaou61.plugento.kernel.api.extension.ExtensionConfigProvider;
import io.github.xiaou61.plugento.kernel.api.extension.ExtensionManifest;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigMapper;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigRow;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionRuntimeSettingMapper;
import io.github.xiaou61.plugento.kernel.security.SecretBox;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 按扩展 id 解析插件启动环境变量：已保存配置（含解密后的密钥）优先，否则回落 manifest 的默认值。 */
@Component
public class ExtensionConfigResolver implements ExtensionConfigProvider {

    public static final String ENV_PREFIX = "PLUGENTO_CONFIG_";

    public static final String ISOLATION_GLOBAL = "GLOBAL";
    public static final String ISOLATION_WORKSPACE = "WORKSPACE";

    private final ExtensionManager extensionManager;
    private final ExtensionConfigMapper configMapper;
    private final ExtensionRuntimeSettingMapper runtimeSettingMapper;
    private final SecretBox secretBox;

    public ExtensionConfigResolver(ExtensionManager extensionManager,
            ExtensionConfigMapper configMapper,
            ExtensionRuntimeSettingMapper runtimeSettingMapper,
            SecretBox secretBox) {
        this.extensionManager = extensionManager;
        this.configMapper = configMapper;
        this.runtimeSettingMapper = runtimeSettingMapper;
        this.secretBox = secretBox;
    }

    @Override
    public boolean workspaceIsolated(String extensionId) {
        return !ISOLATION_GLOBAL.equalsIgnoreCase(mode(extensionId));
    }

    public static String normalizeMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return ISOLATION_WORKSPACE;
        }
        String value = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (ISOLATION_GLOBAL.equals(value) || ISOLATION_WORKSPACE.equals(value)) {
            return value;
        }
        throw new IllegalArgumentException("运行隔离模式仅支持 WORKSPACE 或 GLOBAL：" + raw);
    }

    private String mode(String extensionId) {
        String stored = extensionId == null ? null : runtimeSettingMapper.findMode(extensionId);
        return stored == null || stored.isBlank() ? ISOLATION_WORKSPACE : stored.trim().toUpperCase(java.util.Locale.ROOT);
    }

    @Override
    public Map<String, String> configEnv(String extensionId) {
        if (extensionId == null || extensionId.isBlank()) {
            return Map.of();
        }
        List<ExtensionConfigRow> rows = ISOLATION_GLOBAL.equalsIgnoreCase(mode(extensionId))
                ? configMapper.listByExtensionGlobal(extensionId)
                : configMapper.listByExtensionId(extensionId);
        return buildEnv(extensionId, rows);
    }

    @Override
    public Map<String, String> configEnv(String extensionId, Long workspaceId) {
        if (extensionId == null || extensionId.isBlank()) {
            return Map.of();
        }
        List<ExtensionConfigRow> rows;
        if (ISOLATION_GLOBAL.equalsIgnoreCase(mode(extensionId))) {
            rows = configMapper.listByExtensionGlobal(extensionId);
        } else if (workspaceId != null) {
            rows = configMapper.listByWorkspaceAndExtension(workspaceId, extensionId);
        } else {
            // 无工作区上下文的工具元数据探测：只用清单默认值，不能带入任意工作区的密钥
            rows = List.of();
        }
        return buildEnv(extensionId, rows);
    }

    private Map<String, String> buildEnv(String extensionId, List<ExtensionConfigRow> rows) {
        List<ExtensionConfigField> fields = ExtensionConfigSchema.parse(
                extensionManager.find(extensionId)
                        .map(ExtensionManifest::configSchemaJson)
                        .orElse(null));
        if (fields.isEmpty()) {
            return Map.of();
        }
        Map<String, ExtensionConfigRow> saved = new LinkedHashMap<>();
        for (ExtensionConfigRow row : rows) {
            saved.putIfAbsent(row.configKey, row);
        }
        Map<String, String> env = new LinkedHashMap<>();
        for (ExtensionConfigField field : fields) {
            String value = null;
            ExtensionConfigRow row = saved.get(field.key());
            if (row != null && row.valueEnc != null && !row.valueEnc.isBlank()) {
                try {
                    value = secretBox.decrypt(row.valueEnc);
                } catch (RuntimeException ignored) {
                    // 密钥轮换后旧密文无法解密时回落默认值
                }
            }
            if (value == null) {
                value = field.defaultValue();
            }
            if (value != null) {
                env.put(ENV_PREFIX + field.key(), value);
            }
        }
        return env;
    }
}
