package io.github.xiaou61.plugento.kernel.api.module;

import java.util.List;

/**
 * 可选平台模块的声明：标识、展示信息、能力清单、管理端菜单、依赖的其他模块 id，
 * 以及可选的功能开关 key（为 null 表示跟随部署装配，不受管理端开关控制）。
 */
public record ModuleDescriptor(
        String id,
        String name,
        String description,
        List<String> capabilities,
        List<String> adminMenus,
        List<String> requires,
        String featureKey) {

    public ModuleDescriptor {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("模块 id 不能为空");
        }
        name = name == null || name.isBlank() ? id : name;
        description = description == null ? "" : description;
        capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
        adminMenus = adminMenus == null ? List.of() : List.copyOf(adminMenus);
        requires = requires == null ? List.of() : List.copyOf(requires);
        featureKey = featureKey == null || featureKey.isBlank() ? null : featureKey;
    }

    public ModuleDescriptor(String id, String name, String description, List<String> capabilities,
            List<String> adminMenus, List<String> requires) {
        this(id, name, description, capabilities, adminMenus, requires, null);
    }
}
