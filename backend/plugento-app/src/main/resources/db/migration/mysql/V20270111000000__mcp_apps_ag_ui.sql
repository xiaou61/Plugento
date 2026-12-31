-- 0.0.2-rc.2 MCP Apps 与 AG-UI/A2UI 交互协议（ADR-0101）：交互产物扩展字段 + UI 资源审查缓存 + MCP App 模型上下文
ALTER TABLE `html_widgets`
  ADD COLUMN `kind` varchar(16) NOT NULL DEFAULT 'HTML',
  ADD COLUMN `source_ref` varchar(120) DEFAULT NULL,
  ADD COLUMN `source_uri` varchar(400) DEFAULT NULL,
  ADD COLUMN `payload_json` mediumtext DEFAULT NULL;

CREATE TABLE `mcp_ui_resources` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `server_ref` varchar(120) NOT NULL,
  `resource_uri` varchar(400) NOT NULL,
  `name` varchar(200) NOT NULL,
  `mime_type` varchar(120) NOT NULL,
  `html` mediumtext NOT NULL,
  `sha256` varchar(64) NOT NULL,
  `size_bytes` bigint NOT NULL DEFAULT '0',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `fetched_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mcp_ui_resources_server_uri` (`server_ref`,`resource_uri`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `mcp_ui_contexts` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `widget_id` bigint NOT NULL,
  `session_id` bigint NOT NULL,
  `workspace_id` bigint NOT NULL,
  `server_ref` varchar(120) NOT NULL DEFAULT '',
  `resource_uri` varchar(400) NOT NULL DEFAULT '',
  `context_json` mediumtext NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mcp_ui_contexts_widget` (`widget_id`),
  KEY `idx_mcp_ui_contexts_session` (`session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
