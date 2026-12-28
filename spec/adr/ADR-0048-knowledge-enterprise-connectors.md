# ADR-0048 · 知识库企业数据源连接器扩展（Confluence / 飞书云文档 + 凭据加密）

- 状态：Accepted（2026-12-28 落地，目标版本 `0.0.1-rc.4`）
- 日期：2026-12-28
- 相关：[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0040](ADR-0040-knowledge-phase3.md)

## 背景

rc.3 知识库 Phase 3 的 `knowledge_sources` 仅支持 `http-json` 且配置明文保存。R4-11 首期补齐两类常见企业文档源并引入加密凭据：Confluence（空间页面只读同步）与飞书云文档（按 document id 拉取 `raw_content`）。

## 决策

1. `knowledge_sources` 新增 `secrets_enc TEXT NULL`；创建来源时 `secrets` 字段经 `SecretCipher` 加密保存，列表视图只返回 `configuredSecrets` 字段名，不回显值。
2. `DocumentSourceConnector` 支持三种 `connectorType`：
   - `http-json`（既有）；
   - `confluence`：config `{baseUrl, spaceKey, limit?}`，secrets `email`/`apiToken`，调用 `/rest/api/content?spaceKey=&type=page&expand=body.storage`，HTML 转纯文本后作为 markdown 文档写入；
   - `feishu-docx`：config `{documentIds:[...], apiBaseUrl?}`，secrets `appId`/`appSecret`，获取 `tenant_access_token`（内存缓存）后逐个拉取 `/open-apis/docx/v1/documents/{id}/raw_content`。
3. 同步逻辑沿用同名文件 + SHA-256 校验幂等替换，不新增同步表；创建/同步接口校验连接器类型与必填凭据，错误写入 `last_error`。

## 后果

- 正面：真实企业文档源可只读同步，凭据加密只写不回显；新增连接器仅扩展 `DocumentSourceConnector` 分发。
- 代价：仅支持全量拉取（每次同步列空间前 N 页/逐个文档），不做增量游标与权限映射；外部站点不可达时同步失败在 `last_error` 呈现。

## 参考

- 实现：`backend/plugento-knowledge/.../DocumentSourceConnector.java`、`KnowledgeService.java`、`frontend/apps/admin/src/features/knowledge/`
- 测试：`DocumentSourceConnectorTest`、`KnowledgeIntegrationTest`
