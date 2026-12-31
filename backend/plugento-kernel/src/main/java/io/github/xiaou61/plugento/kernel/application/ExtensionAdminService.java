package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.kernel.api.admin.ExtensionAdminApi;
import io.github.xiaou61.plugento.kernel.api.admin.ExtensionView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.extension.ExtensionManifest;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.mcp.McpHost;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.extension.ExtensionConfigResolver;
import io.github.xiaou61.plugento.kernel.extension.ExtensionConfigSchema;
import io.github.xiaou61.plugento.kernel.extension.ExtensionManager;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigMapper;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigRow;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionInstallationMapper;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionInstallationRow;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionRuntimeSettingMapper;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionRuntimeSettingRow;
import io.github.xiaou61.plugento.kernel.security.SecretBox;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 扩展管理：把内置扩展与本地插件同步到 extension_installations，并支持启停。 */
@Service
public class ExtensionAdminService implements ExtensionAdminApi {

    private final ExtensionManager extensionManager;
    private final ExtensionInstallationMapper installationMapper;
    private final ExtensionConfigMapper configMapper;
    private final ExtensionRuntimeSettingMapper runtimeSettingMapper;
    private final ToolRegistry toolRegistry;
    private final SecretBox secretBox;
    private final SlotRegistry slotRegistry;

    public ExtensionAdminService(ExtensionManager extensionManager,
            ExtensionInstallationMapper installationMapper,
            ExtensionConfigMapper configMapper,
            ExtensionRuntimeSettingMapper runtimeSettingMapper,
            ToolRegistry toolRegistry,
            SecretBox secretBox,
            SlotRegistry slotRegistry) {
        this.extensionManager = extensionManager;
        this.installationMapper = installationMapper;
        this.configMapper = configMapper;
        this.runtimeSettingMapper = runtimeSettingMapper;
        this.toolRegistry = toolRegistry;
        this.secretBox = secretBox;
        this.slotRegistry = slotRegistry;
    }

    @Override
    @Transactional
    public PageResult<ExtensionView> list(long workspaceId, PageQuery query) {
        Map<String, ExtensionInstallationRow> rows = sync(workspaceId);
        // 一次读取全部运行隔离模式，避免每个扩展各查一次 extension_runtime_settings
        Map<String, String> modes = runtimeModes();
        List<ExtensionView> out = new ArrayList<>();
        for (ExtensionManifest manifest : extensionManager.list()) {
            ExtensionInstallationRow row = rows.get(manifest.id());
            if (row == null) {
                continue;
            }
            out.add(toView(manifest, row, modes));
        }
        out.sort(java.util.Comparator.comparing(ExtensionView::id));
        return PageResult.slice(out, query);
    }

    @Override
    @Transactional
    public ExtensionView setEnabled(long workspaceId, String extensionId, boolean enabled) {
        ExtensionManifest manifest = extensionManager.find(extensionId)
                .orElseThrow(() -> new NotFoundException("扩展不存在：" + extensionId));
        Map<String, ExtensionInstallationRow> rows = sync(workspaceId);
        ExtensionInstallationRow row = rows.get(extensionId);
        boolean beforeEnabled = row.enabled == null || row.enabled;
        installationMapper.updateEnabled(row.id, enabled, Instant.now());
        row.enabled = enabled;
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("extensionId", extensionId);
        before.put("enabled", beforeEnabled);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("extensionId", extensionId);
        after.put("enabled", enabled);
        AuditChanges.record("enabled", before, after);
        return toView(manifest, row);
    }

    @Override
    @Transactional
    public ExtensionView setRuntimeIsolation(long workspaceId, String extensionId, String runtimeIsolation) {
        ExtensionManifest manifest = extensionManager.find(extensionId)
                .orElseThrow(() -> new NotFoundException("扩展不存在：" + extensionId));
        String mode = ExtensionConfigResolver.normalizeMode(runtimeIsolation);
        Map<String, ExtensionInstallationRow> rows = sync(workspaceId);
        ExtensionInstallationRow row = rows.get(extensionId);
        if (row == null) {
            throw new NotFoundException("扩展尚未安装：" + extensionId);
        }
        String beforeMode = runtimeIsolationOf(extensionId);
        if (mode.equals(beforeMode)) {
            // 隔离模式未变化：不重复写库、不重启插件连接
            return toView(manifest, row);
        }
        runtimeSettingMapper.upsert(extensionId, mode, Instant.now());
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("extensionId", extensionId);
        before.put("runtimeIsolation", beforeMode);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("extensionId", extensionId);
        after.put("runtimeIsolation", mode);
        AuditChanges.record("runtimeIsolation", before, after);
        toolRegistry.resetProvider(extensionId);
        return toView(manifest, row);
    }


    @Override
    @Transactional
    public ExtensionConfigView getConfig(long workspaceId, String extensionId) {
        ExtensionManifest manifest = extensionManager.find(extensionId)
                .orElseThrow(() -> new NotFoundException("扩展不存在：" + extensionId));
        ExtensionInstallationRow installation = sync(workspaceId).get(extensionId);
        if (installation == null) {
            throw new NotFoundException("扩展尚未安装：" + extensionId);
        }
        List<ExtensionConfigField> fields = ExtensionConfigSchema.parse(manifest.configSchemaJson());
        Map<String, ExtensionConfigRow> saved = new LinkedHashMap<>();
        List<ExtensionConfigRow> storedRows = isGlobal(extensionId)
                ? configMapper.listByExtensionGlobal(extensionId)
                : configMapper.listByInstallation(installation.id);
        for (ExtensionConfigRow row : storedRows) {
            saved.put(row.configKey, row);
        }
        Map<String, String> values = new LinkedHashMap<>();
        List<String> configuredSecrets = new ArrayList<>();
        for (ExtensionConfigField field : fields) {
            ExtensionConfigRow row = saved.get(field.key());
            if (!field.secret() && row != null && row.valueEnc != null) {
                try {
                    values.put(field.key(), secretBox.decrypt(row.valueEnc));
                } catch (RuntimeException ignored) {
                    // 密钥轮换后旧密文无法解密时，管理端留空重新配置
                }
            } else if (field.secret() && row != null && row.valueEnc != null && !row.valueEnc.isBlank()) {
                configuredSecrets.add(field.key());
            }
        }
        return new ExtensionConfigView(extensionId, fields, values, configuredSecrets);
    }

    @Override
    @Transactional
    public void saveConfig(long workspaceId, String extensionId, Map<String, String> values) {
        ExtensionManifest manifest = extensionManager.find(extensionId)
                .orElseThrow(() -> new NotFoundException("扩展不存在：" + extensionId));
        ExtensionInstallationRow installation = sync(workspaceId).get(extensionId);
        if (installation == null) {
            throw new NotFoundException("扩展尚未安装：" + extensionId);
        }
        Map<String, String> incoming = values == null ? Map.of() : values;
        boolean global = isGlobal(extensionId);
        Map<String, ExtensionConfigRow> saved = new LinkedHashMap<>();
        List<ExtensionConfigRow> existingRows = global
                ? configMapper.listByExtensionGlobal(extensionId)
                : configMapper.listByInstallation(installation.id);
        for (ExtensionConfigRow existing : existingRows) {
            saved.put(existing.configKey, existing);
        }
        Map<String, String> beforeConfig = new LinkedHashMap<>();
        Map<String, String> afterConfig = new LinkedHashMap<>();
        boolean changed = false;
        for (ExtensionConfigField field : ExtensionConfigSchema.parse(manifest.configSchemaJson())) {
            ExtensionConfigRow existing = saved.get(field.key());
            if (existing != null && existing.valueEnc != null && !existing.valueEnc.isBlank()) {
                if (field.secret()) {
                    beforeConfig.put(field.key(), "******");
                } else {
                    try {
                        beforeConfig.put(field.key(), secretBox.decrypt(existing.valueEnc));
                    } catch (RuntimeException ignored) {
                        // 旧密文无法解密时不做差异对比
                    }
                }
            }
            if (!incoming.containsKey(field.key())) {
                continue;
            }
            String value = incoming.get(field.key());
            if (value == null) {
                continue;
            }
            if (field.secret() && value.isBlank()) {
                continue;
            }
            if (!field.secret() && value.equals(beforeConfig.get(field.key()))) {
                // 非密文值未变化：不重复写库、不触发插件重连
                afterConfig.put(field.key(), value);
                continue;
            }
            changed = true;
            if (field.secret()) {
                afterConfig.put(field.key(), "******（已更新）");
            } else {
                afterConfig.put(field.key(), value);
            }
            ExtensionConfigRow row = new ExtensionConfigRow();
            row.installationId = installation.id;
            row.configKey = field.key();
            row.valueEnc = secretBox.encrypt(value);
            row.isSecret = field.secret();
            row.updatedAt = Instant.now();
            if (global) {
                configMapper.upsertGlobal(extensionId, row.configKey, row.valueEnc, row.isSecret, row.updatedAt);
            } else {
                configMapper.upsert(row);
            }
        }
        if (changed) {
            Map<String, Object> before = new LinkedHashMap<>();
            before.put("extensionId", extensionId);
            before.put("values", beforeConfig);
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("extensionId", extensionId);
            after.put("values", afterConfig);
            AuditChanges.record("config", before, after);
            // 配置确有变化才重置插件连接（MCP 插件重置会重启子进程，约 150ms）
            toolRegistry.resetProvider(extensionId);
        }
    }

    @Override
    public ExtensionLogView logs(long workspaceId, String extensionId, int tail) {
        extensionManager.find(extensionId)
                .orElseThrow(() -> new NotFoundException("扩展不存在：" + extensionId));
        ExtensionInstallationRow installation = installationMapper.find(workspaceId, extensionId).orElse(null);
        int limit = Math.max(1, Math.min(tail, 500));
        List<String> lines = List.of();
        boolean connected = false;
        try {
            McpHost mcpHost = slotRegistry.get(SlotType.MCP_HOST, McpHost.class, workspaceId);
            lines = mcpHost.logs(extensionId, limit);
            connected = mcpHost.isConnected(extensionId);
        } catch (RuntimeException ignored) {
            // MCP Host 槽位不可用时只返回安装状态
        }
        return new ExtensionLogView(
                extensionId,
                installation == null ? "UNKNOWN" : installation.runtimeState,
                installation == null || installation.enabled == null || installation.enabled,
                connected,
                installation == null ? null : installation.lastError,
                lines);
    }

    private Map<String, ExtensionInstallationRow> sync(long workspaceId) {
        Map<String, ExtensionInstallationRow> rows = installationMapper.listByWorkspace(workspaceId).stream()
                .collect(Collectors.toMap(r -> r.extensionId, Function.identity(), (a, b) -> a));
        Instant now = Instant.now();
        for (ExtensionManifest manifest : extensionManager.list()) {
            if (rows.containsKey(manifest.id())) {
                continue;
            }
            TrustLevel trust = extensionManager.loadedPlugin(manifest.id())
                    .map(ExtensionManager.LoadedPlugin::trustLevel)
                    .orElse(TrustLevel.BUILTIN);
            ExtensionInstallationRow row = new ExtensionInstallationRow();
            row.workspaceId = workspaceId;
            row.extensionId = manifest.id();
            row.kind = manifest.kind().name();
            row.version = manifest.version();
            row.trustLevel = trust.name().toLowerCase();
            row.enabled = true;
            row.runtimeState = "READY";
            row.createdAt = now;
            row.updatedAt = now;
            installationMapper.insert(row);
            rows.put(row.extensionId, row);
        }
        return rows;
    }

    private boolean isGlobal(String extensionId) {
        return ExtensionConfigResolver.ISOLATION_GLOBAL.equals(runtimeIsolationOf(extensionId));
    }

    private String runtimeIsolationOf(String extensionId) {
        String stored = runtimeSettingMapper.findMode(extensionId);
        return normalizeMode(stored);
    }

    private static String normalizeMode(String stored) {
        return stored == null || stored.isBlank()
                ? ExtensionConfigResolver.ISOLATION_WORKSPACE
                : ExtensionConfigResolver.normalizeMode(stored);
    }

    private Map<String, String> runtimeModes() {
        Map<String, String> modes = new LinkedHashMap<>();
        for (ExtensionRuntimeSettingRow row : runtimeSettingMapper.listAll()) {
            if (row.extensionId != null) {
                modes.put(row.extensionId, normalizeMode(row.isolationMode));
            }
        }
        return modes;
    }

    private ExtensionView toView(ExtensionManifest manifest, ExtensionInstallationRow row) {
        return toView(manifest, row, null);
    }

    private ExtensionView toView(ExtensionManifest manifest, ExtensionInstallationRow row, Map<String, String> modes) {
        ExtensionManager.LoadedPlugin loaded = extensionManager.loadedPlugin(manifest.id()).orElse(null);
        TrustLevel trust = loaded == null ? TrustLevel.BUILTIN : loaded.trustLevel();
        String serverRef = loaded == null || loaded.mcp() == null ? null : loaded.mcp().serverRef();
        java.util.List<String> mcpTools = loaded == null || loaded.mcp() == null
                ? java.util.List.of() : loaded.mcp().tools();
        java.util.Map<String, java.util.List<String>> toolAliases = loaded == null || loaded.mcp() == null
                ? java.util.Map.of() : loaded.mcp().toolAliases();
        String runtimeIsolation = modes == null
                ? runtimeIsolationOf(manifest.id())
                : modes.getOrDefault(manifest.id(), ExtensionConfigResolver.ISOLATION_WORKSPACE);
        return new ExtensionView(
                manifest.id(),
                manifest.name(),
                manifest.version(),
                manifest.kind(),
                manifest.description(),
                trust,
                row.enabled == null || row.enabled,
                row.runtimeState == null ? "READY" : row.runtimeState,
                extensionManager.isBuiltin(manifest.id()),
                serverRef,
                mcpTools,
                toolAliases,
                loaded != null && !extensionManager.isBuiltin(manifest.id())
                        && extensionManager.isInstalled(manifest.id()),
                runtimeIsolation);
    }
}
