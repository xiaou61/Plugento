package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.tool.ModuleToolProvider;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
    private final Set<String> disabled = ConcurrentHashMap.newKeySet();

    public void register(String extensionId, TrustLevel trustLevel, ToolProvider provider) {
        registrations.removeIf(reg -> {
            if (reg.extensionId().equals(extensionId)) {
                resetQuietly(reg.provider());
                return true;
            }
            return false;
        });
        registrations.add(new Registration(extensionId, trustLevel, provider));
        disabled.remove(extensionId);
    }

    public void unregister(String extensionId) {
        registrations.removeIf(reg -> {
            if (reg.extensionId().equals(extensionId)) {
                resetQuietly(reg.provider());
                return true;
            }
            return false;
        });
        disabled.remove(extensionId);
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

    public void setEnabled(String extensionId, boolean enabled) {
        if (enabled) {
            disabled.remove(extensionId);
        } else {
            disabled.add(extensionId);
        }
    }

    public boolean isEnabled(String extensionId) {
        return !disabled.contains(extensionId);
    }

    /** 全部已启用工具（不按工作区功能开关/Agent 授权过滤，供管理端与测试展示）。 */
    public List<ToolDescriptor> listDescriptors() {
        List<ToolDescriptor> out = new ArrayList<>();
        for (Registration registration : registrations) {
            if (disabled.contains(registration.extensionId())) {
                continue;
            }
            out.addAll(descriptorsOf(registration, null));
        }
        return out;
    }

    /** 指定工作区与 Agent 可用插件范围下，模型可见的工具集合（模块工具按运行时开关与自身授权规则过滤）。 */
    public List<ToolDescriptor> listDescriptors(long workspaceId, List<String> allowedPlugins) {
        List<ToolDescriptor> out = new ArrayList<>();
        for (Registration registration : registrations) {
            if (disabled.contains(registration.extensionId()) || !isAvailable(registration, workspaceId)) {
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

    private static List<ToolDescriptor> descriptorsOf(Registration registration, Long workspaceId) {
        List<ToolDescriptor> out = new ArrayList<>();
        try {
            for (ToolDescriptor descriptor : registration.provider().listTools(workspaceId)) {
                out.add(new ToolDescriptor(
                        descriptor.name(),
                        descriptor.description(),
                        descriptor.inputSchemaJson(),
                        descriptor.readOnly(),
                        descriptor.destructive(),
                        descriptor.origin() == null ? registration.extensionId() : descriptor.origin()));
            }
        } catch (RuntimeException e) {
            log.warn("读取插件工具失败：extension={}，原因={}", registration.extensionId(), e.getMessage());
        }
        return out;
    }

    public boolean requiresPluginGrant(Registration registration) {
        if (registration.provider() instanceof ModuleToolProvider moduleProvider) {
            return moduleProvider.requiresPluginGrant();
        }
        return true;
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
        for (Registration registration : registrations) {
            if (disabled.contains(registration.extensionId())) {
                continue;
            }
            if (workspaceId != null && !isAvailable(registration, workspaceId)) {
                continue;
            }
            boolean moduleTool = registration.provider() instanceof ModuleToolProvider;
            if (!moduleTool && !toolName.startsWith(registration.extensionId() + "__")) {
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
