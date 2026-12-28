package io.github.xiaou61.plugento.kernel.module;

import io.github.xiaou61.plugento.kernel.api.module.CapabilitiesView;
import io.github.xiaou61.plugento.kernel.api.module.ModuleCatalog;
import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.ModuleView;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 可选平台模块注册表：收集已装配的 PlatformModule Bean，校验 id 唯一与依赖完整；
 * 对外提供能力清单（GET /api/v1/capabilities），按工作区功能开关过滤后供前端渲染菜单与入口。
 */
@Component
public class ModuleRegistry implements ModuleCatalog {

    private final Map<String, ModuleDescriptor> descriptors = new LinkedHashMap<>();
    private final PlatformSettingsApi settingsApi;
    private final CapabilitiesView view;

    @Autowired
    public ModuleRegistry(List<PlatformModule> modules, PlatformSettingsApi settingsApi) {
        this.settingsApi = settingsApi;
        this.view = registerAndBuild(modules);
    }

    ModuleRegistry(List<PlatformModule> modules) {
        this.settingsApi = null;
        this.view = registerAndBuild(modules);
    }

    private CapabilitiesView registerAndBuild(List<PlatformModule> modules) {
        for (PlatformModule module : modules) {
            ModuleDescriptor descriptor = module.descriptor();
            if (descriptors.putIfAbsent(descriptor.id(), descriptor) != null) {
                throw new IllegalStateException("重复的平台模块 id：" + descriptor.id());
            }
        }
        for (ModuleDescriptor descriptor : descriptors.values()) {
            for (String required : descriptor.requires()) {
                if (!descriptors.containsKey(required)) {
                    throw new IllegalStateException(
                            "模块 " + descriptor.id() + " 依赖的模块未启用：" + required);
                }
            }
        }
        java.util.Set<String> visiting = new java.util.HashSet<>();
        java.util.Set<String> visited = new java.util.HashSet<>();
        for (ModuleDescriptor descriptor : descriptors.values()) {
            detectCycle(descriptor.id(), visiting, visited);
        }
        return buildView(descriptors.values());
    }

    private void detectCycle(String id, java.util.Set<String> visiting, java.util.Set<String> visited) {
        if (visited.contains(id)) {
            return;
        }
        if (!visiting.add(id)) {
            throw new IllegalStateException("模块依赖存在环：" + id);
        }
        ModuleDescriptor descriptor = descriptors.get(id);
        if (descriptor != null) {
            for (String required : descriptor.requires()) {
                detectCycle(required, visiting, visited);
            }
        }
        visiting.remove(id);
        visited.add(id);
    }

    @Override
    public CapabilitiesView view() {
        return view;
    }

    @Override
    public CapabilitiesView viewFor(long workspaceId) {
        if (settingsApi == null) {
            return view;
        }
        // 一次读取全部开关，避免按模块逐个查库（每个模块一次 workspace_settings 查询）
        Map<String, Object> settings = settingsApi.effectiveValues(workspaceId);
        List<ModuleDescriptor> enabled = new ArrayList<>();
        for (ModuleDescriptor descriptor : descriptors.values()) {
            if (isEnabled(descriptor, settings)) {
                enabled.add(descriptor);
            }
        }
        return buildView(enabled);
    }

    @Override
    public boolean hasCapability(String capability) {
        return view.capabilities().contains(capability);
    }

    private boolean isEnabled(ModuleDescriptor descriptor, Map<String, Object> settings) {
        if (descriptor.featureKey() != null && !Boolean.TRUE.equals(settings.get(descriptor.featureKey()))) {
            return false;
        }
        for (String required : descriptor.requires()) {
            ModuleDescriptor dependency = descriptors.get(required);
            if (dependency != null && !isEnabled(dependency, settings)) {
                return false;
            }
        }
        return true;
    }

    private static CapabilitiesView buildView(Iterable<ModuleDescriptor> modules) {
        Set<String> capabilities = new TreeSet<>();
        List<ModuleView> views = new ArrayList<>();
        for (ModuleDescriptor descriptor : modules) {
            capabilities.addAll(descriptor.capabilities());
            views.add(new ModuleView(descriptor.id(), descriptor.name(), descriptor.description(),
                    descriptor.capabilities(), descriptor.adminMenus()));
        }
        views.sort(Comparator.comparing(ModuleView::id));
        return new CapabilitiesView(capabilities, views);
    }
}
