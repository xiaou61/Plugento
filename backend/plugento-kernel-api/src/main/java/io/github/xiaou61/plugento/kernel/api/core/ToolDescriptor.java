package io.github.xiaou61.plugento.kernel.api.core;

import java.util.List;

/**
 * 工具描述。{@code readOnly} / {@code destructive} 来自插件 annotations 或清单，
 * 内核只对 builtin / verified 扩展信任只读标注；{@code aliases} 为可选检索别名（插件清单
 * {@code mcp.toolAliases} 声明，默认空列表，ADR-0090）。
 */
public record ToolDescriptor(
        String name,
        String description,
        String inputSchemaJson,
        boolean readOnly,
        boolean destructive,
        String origin,
        List<String> aliases) {

    public ToolDescriptor {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
    }

    /** 兼容旧 6 参构造：无别名。 */
    public ToolDescriptor(String name, String description, String inputSchemaJson,
            boolean readOnly, boolean destructive, String origin) {
        this(name, description, inputSchemaJson, readOnly, destructive, origin, List.of());
    }
}
