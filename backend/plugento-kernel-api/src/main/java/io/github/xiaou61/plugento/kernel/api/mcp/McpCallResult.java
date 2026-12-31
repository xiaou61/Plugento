package io.github.xiaou61.plugento.kernel.api.mcp;

import io.github.xiaou61.plugento.kernel.api.core.ArtifactRef;
import java.util.List;

/**
 * 一次经 MCP 网关执行的 tools/call 结果。resultType 为 complete / input_required（MRTR）/ task（Tasks 扩展）；
 * inputRequestsJson / requestState / taskJson 仅在对应 resultType 下非空（JSON 字符串）。
 * structuredContentJson 为结构化结果原文（JSON 字符串，可空），供 MCP Apps 界面通过 postMessage 接收 toolresult（ADR-0101）。
 */
public record McpCallResult(
        String content,
        boolean error,
        List<ArtifactRef> artifacts,
        String resultType,
        String inputRequestsJson,
        String requestState,
        String taskJson,
        String structuredContentJson) {

    public static final String RESULT_TYPE_COMPLETE = "complete";
    public static final String RESULT_TYPE_INPUT_REQUIRED = "input_required";
    public static final String RESULT_TYPE_TASK = "task";

    public McpCallResult {
        content = content == null ? "" : content;
        artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
        resultType = resultType == null || resultType.isBlank() ? RESULT_TYPE_COMPLETE : resultType;
        inputRequestsJson = inputRequestsJson == null ? "" : inputRequestsJson;
        requestState = requestState == null ? "" : requestState;
        taskJson = taskJson == null ? "" : taskJson;
        structuredContentJson = structuredContentJson == null || structuredContentJson.isBlank()
                ? null : structuredContentJson;
    }

    public McpCallResult(String content, boolean error, List<ArtifactRef> artifacts) {
        this(content, error, artifacts, RESULT_TYPE_COMPLETE, "", "", "", null);
    }

    public McpCallResult(String content, boolean error, List<ArtifactRef> artifacts, String structuredContentJson) {
        this(content, error, artifacts, RESULT_TYPE_COMPLETE, "", "", "", structuredContentJson);
    }

    public McpCallResult(String content, boolean error, List<ArtifactRef> artifacts, String resultType,
            String inputRequestsJson, String requestState, String taskJson) {
        this(content, error, artifacts, resultType, inputRequestsJson, requestState, taskJson, null);
    }

    public boolean inputRequired() {
        return RESULT_TYPE_INPUT_REQUIRED.equals(resultType);
    }

    public boolean task() {
        return RESULT_TYPE_TASK.equals(resultType);
    }
}
