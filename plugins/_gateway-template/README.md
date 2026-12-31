# 网关接入插件模板（`_gateway-template`）

下划线开头的目录不会被当作插件加载；复制本目录为 `plugins/<你的插件 id>/` 后修改 `plugin.json` 与 `skills/`，即可作为「能力接入包」通过 MCP 网关接入。

## 清单要点

- `mcp.transport` 固定为 `"gateway"`，`mcp.serverRef` 必须在网关中已登记（`mcp-gateway/` 管理端「MCP 网关」页）。
- `mcp.tools` 为工具白名单数组或 `"*"`；`mcp.toolAliases` 提供 `tool_search` 中文/业务别名；`mcp.timeoutSeconds` 默认 60。
- 不需要、也不能声明 `config[].type="secret"`：上游凭据由网关加密保管并按工作区/Server 注入。
- 协议版本无需在清单中声明：网关连接每个 MCP Server 时自动协商 `2026-07-28`（无状态 + `server/discover` + MRTR + Tasks 扩展）或回退 `2025-06-18`。

## MCP 2026-07-28 工具返回语义

- 普通结果：`content` + `structuredContent` + `isError`（与旧版一致）。
- MRTR（`resultType: "input_required"` + `inputRequests`）：上游需要用户确认/澄清（`elicitation/create`）或模型补全（`sampling/createMessage`）时，网关透传 `inputRequests` / `requestState`；Plugento 目前把它转成面向模型的确认/澄清说明，随后由模型向用户确认并重试工具（确认策略仍由 `PolicyProvider` 判定）。
- Tasks 扩展（`resultType: "task"` + `taskId`）：长工具应返回任务句柄并实现 `tasks/get` 轮询（`working / input_required / completed / failed / cancelled`）、`tasks/update` 回填与 `tasks/cancel`；Plugento 会把任务登记到后台任务中心 `MCP_TASK_POLL` 轮询。

## 联调

启动 Mock MCP Server（`cd mcp-gateway && go run ./cmd/plugento-mock-mcp`，默认 `127.0.0.1:9200/mcp`）并在网关登记 `http://127.0.0.1:9200/mcp`，可用 `ask_confirm` / `ask_sampling` / `start_task` / `trigger_tools_changed` / `whoami` 验证 MRTR、Tasks、`subscriptions/listen` 与 OTel trace 透传；完整说明见 `docs/plugin-development.md` 第 7、8 节与 `spec/extensions/mcp-gateway-plugin-spec.md` 第 13 节。
