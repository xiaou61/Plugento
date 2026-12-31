package io.github.xiaou61.plugento.kernel.api.mcp;

import java.util.List;

/** MCP 2026-07-28 server/discover 的归一化结果：协商到的协议版本、支持版本、服务端能力与身份。 */
public record McpDiscoverView(
        String serverRef,
        String protocolVersion,
        List<String> supportedVersions,
        String capabilitiesJson,
        String serverInfoJson,
        String instructions) {

    public McpDiscoverView {
        serverRef = serverRef == null ? "" : serverRef;
        protocolVersion = protocolVersion == null ? "" : protocolVersion;
        supportedVersions = supportedVersions == null ? List.of() : List.copyOf(supportedVersions);
        capabilitiesJson = capabilitiesJson == null ? "" : capabilitiesJson;
        serverInfoJson = serverInfoJson == null ? "" : serverInfoJson;
        instructions = instructions == null ? "" : instructions;
    }
}
