package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.tool.ModuleToolProvider;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionInstallationMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 工具提供者注册表：汇总所有已装插件/模块提供的工具，并把 origin / 可信等级一起交给内核。 */
@Component
public class ToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(ToolRegistry.class);

    public record Registration(String extensionId, TrustLevel trustLevel, ToolProvider provider) {}

    public record Resolved(Registration registration, ToolDescriptor descriptor) {}

    private final List<Registration> registrations = new CopyOnWriteArrayList<>();
    private final ExtensionInstallationMapper installationMapper;
    private final java.util.Set<String> warnedReservedNames = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public ToolRegistry(ExtensionInstallationMapper installationMapper) {
        this.installationMapper = installationMapper;
    }

    public void register(String extensionId, TrustLevel trustLevel, ToolProvider provider) {
        registrations.removeIf(reg -> {
            if (reg.extensionId().equals(extensionId)) {
                resetQuietly(reg.provider());
                return true;
            }
            return false;
        });
        registrations.add(new Registration(extensionId, trustLevel, provider));
    }

    public void unregister(String extensionId) {
        registrations.removeIf(reg -> {
            if (reg.extensionId().equals(extensionId)) {
                resetQuietly(reg.provider());
                return true;
            }
            return false;
        });
    }

    /** 扩展配置保存后重置对应提供者，让懒启动的插件进程按新环境变量重连。 */
    public void resetProvider(String extensionId) {
        for (Registration registration : registrations) {
            if (registration.extensionId().equals(extensionId)) {
                resetQuietly(registration.provider());
            }
        }
    }

    private static void resetQuietly(ToolProvider provider) {
        try {
            provider.reset();
        } catch (RuntimeException ignored) {
            // 重置失败不影响后续重新连接
        }
    }

    /** 全部已注册工具（不按工作区启用状态/功能开关/Agent 授权过滤，供管理端与测试展示）。 */
    public List<ToolDescriptor> listDescriptors() {
        List<ToolDescriptor> out = new ArrayList<>();
        for (Registration registration : registrations) {
            out.addAll(descriptorsOf(registration, null));
        }
        return out;
    }

    /** 指定工作区与 Agent 可用插件范围下，模型可见的工具集合（模块工具按运行时开关与自身授权规则过滤）。 */
    public List<ToolDescriptor> listDescriptors(long workspaceId, List<String> allowedPlugins) {
        List<ToolDescriptor> out = new ArrayList<>();
        Map<String, Boolean> enabled = enabledByWorkspace(workspaceId);
        for (Registration registration : registrations) {
            if (!isEnabled(registration.extensionId(), enabled)
                    || !isAvailable(registration, workspaceId)) {
                continue;
            }
            if (requiresPluginGrant(registration) && allowedPlugins != null
                    && !allowedPlugins.contains(registration.extensionId())) {
                continue;
            }
            out.addAll(descriptorsOf(registration, workspaceId));
        }
        return out;
    }

    private List<ToolDescriptor> descriptorsOf(Registration registration, Long workspaceId) {
        List<ToolDescriptor> out = new ArrayList<>();
        try {
            for (ToolDescriptor descriptor : registration.provider().listTools(workspaceId)) {
                if (ToolDiscoveryToolProvider.RESERVED_NAMES.contains(descriptor.name())
                        && !(registration.provider() instanceof ToolDiscoveryToolProvider)) {
                    if (warnedReservedNames.add(registration.extensionId() + ":" + descriptor.name())) {
                        log.warn("插件 {} 注册了保留的发现工具名 {}，已忽略（内核发现工具优先，ADR-0035）",
                                registration.extensionId(), descriptor.name());
                    }
                    continue;
                }
                out.add(new ToolDescriptor(
                        descriptor.name(),
                        descriptor.description(),
                        descriptor.inputSchemaJson(),
                        descriptor.readOnly(),
                        descriptor.destructive(),
                        descriptor.origin() == null ? registration.extensionId() : descriptor.origin(),
                        descriptor.aliases()));
            }
        } catch (RuntimeException e) {
            log.warn("读取插件工具失败：extension={}，原因={}", registration.extensionId(), e.getMessage());
        }
        return out;
    }

    /** 当前工作区可用且属于当前 Agent 授权范围的模块内置工具（ModuleToolProvider 提供，ADR-0035 渐进披露常驻工具）。 */
    public List<ToolDescriptor> listModuleTools(long workspaceId, List<String> allowedPlugins) {
        List<ToolDescriptor> out = new ArrayList<>();
        Map<String, Boolean> enabled = enabledByWorkspace(workspaceId);
        for (Registration registration : registrations) {
            if (!(registration.provider() instanceof ModuleToolProvider)) {
                continue;
            }
            if (!isEnabled(registration.extensionId(), enabled) || !isAvailable(registration, workspaceId)) {
                continue;
            }
            if (requiresPluginGrant(registration) && allowedPlugins != null
                    && !allowedPlugins.contains(registration.extensionId())) {
                continue;
            }
            out.addAll(descriptorsOf(registration, workspaceId));
        }
        return out;
    }

    /** 可做指纹保护的插件/MCP 工具（排除模块内置工具，ADR-0103）。 */
    public List<ToolDescriptor> listFingerprintableDescriptors(long workspaceId) {
        List<ToolDescriptor> out = new ArrayList<>();
        Map<String, Boolean> enabled = enabledByWorkspace(workspaceId);
        for (Registration registration : registrations) {
            if (registration.provider() instanceof ModuleToolProvider) {
                continue;
            }
            if (!isEnabled(registration.extensionId(), enabled) || !isAvailable(registration, workspaceId)) {
                continue;
            }
            out.addAll(descriptorsOf(registration, workspaceId));
        }
        return out;
    }

    public boolean requiresPluginGrant(Registration registration) {
        if (registration.provider() instanceof ModuleToolProvider moduleProvider) {
            return moduleProvider.requiresPluginGrant();
        }
        return true;
    }

    /** 启用状态按工作区安装记录生效；尚未写入安装记录的工作区沿用默认启用。 */
    private Map<String, Boolean> enabledByWorkspace(long workspaceId) {
        Map<String, Boolean> out = new HashMap<>();
        for (var row : installationMapper.listByWorkspace(workspaceId)) {
            out.put(row.extensionId, row.enabled == null || row.enabled);
        }
        return out;
    }

    private boolean isEnabled(String extensionId, long workspaceId) {
        return installationMapper.find(workspaceId, extensionId)
                .map(row -> row.enabled == null || row.enabled)
                .orElse(true);
    }

    private static boolean isEnabled(String extensionId, Map<String, Boolean> enabledByWorkspace) {
        return enabledByWorkspace.getOrDefault(extensionId, true);
    }

    private static boolean isAvailable(Registration registration, long workspaceId) {
        if (registration.provider() instanceof ModuleToolProvider moduleProvider) {
            try {
                return moduleProvider.available(workspaceId);
            } catch (RuntimeException e) {
                return false;
            }
        }
        return true;
    }

    public Optional<Resolved> resolve(String toolName) {
        return resolveInternal(toolName, null);
    }

    public Optional<Resolved> resolve(String toolName, long workspaceId) {
        return resolveInternal(toolName, workspaceId);
    }

    private Optional<Resolved> resolveInternal(String toolName, Long workspaceId) {
        if (toolName == null) {
            return Optional.empty();
        }
        boolean reserved = ToolDiscoveryToolProvider.RESERVED_NAMES.contains(toolName);
        for (Registration registration : registrations) {
            if (reserved && !(registration.provider() instanceof ToolDiscoveryToolProvider)) {
                // 保留的发现工具名：内核发现工具优先（ADR-0035）
                continue;
            }
            if (workspaceId != null && !isAvailable(registration, workspaceId)) {
                continue;
            }
            boolean moduleTool = registration.provider() instanceof ModuleToolProvider;
            if (!moduleTool && !toolName.startsWith(registration.extensionId() + "__")) {
                continue;
            }
            if (workspaceId != null && !isEnabled(registration.extensionId(), workspaceId)) {
                continue;
            }
            try {
                for (ToolDescriptor descriptor : registration.provider().listTools(workspaceId)) {
                    if (toolName.equals(descriptor.name())) {
                        return Optional.of(new Resolved(registration, descriptor));
                    }
                }
            } catch (RuntimeException e) {
                log.warn("解析工具失败：extension={}，原因={}", registration.extensionId(), e.getMessage());
            }
        }
        return Optional.empty();
    }

    public List<Registration> registrations() {
        return List.copyOf(registrations);
    }
}
