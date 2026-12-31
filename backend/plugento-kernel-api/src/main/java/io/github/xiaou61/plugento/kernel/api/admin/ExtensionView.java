package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.extension.ExtensionKind;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import java.util.List;
import java.util.Map;

public record ExtensionView(
        String id,
        String name,
        String version,
        ExtensionKind kind,
        String description,
        TrustLevel trustLevel,
        boolean enabled,
        String runtimeState,
        boolean builtin,
        String serverRef,
        List<String> mcpTools,
        Map<String, List<String>> toolAliases,
        boolean removable,
        String runtimeIsolation) {

    public ExtensionView {
        mcpTools = mcpTools == null ? List.of() : List.copyOf(mcpTools);
        toolAliases = toolAliases == null ? Map.of() : Map.copyOf(toolAliases);
    }
}


