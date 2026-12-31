-- 0.0.2-rc.2 A2A v1.0 双向互操作（ADR-0099）：远程 A2A Agent 登记、A2A 任务映射、工作流 A2A 步骤列
CREATE TABLE `a2a_remote_agents` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(200) NOT NULL,
  `description` varchar(1000) NOT NULL DEFAULT '',
  `agent_card_url` varchar(1000) NOT NULL,
  `endpoint_url` varchar(1000) NOT NULL,
  `protocol_binding` varchar(32) NOT NULL,
  `protocol_version` varchar(16) NOT NULL,
  `tenant` varchar(200) DEFAULT NULL,
  `trust_level` varchar(16) NOT NULL DEFAULT 'community',
  `auth_type` varchar(16) NOT NULL DEFAULT 'NONE',
  `auth_header_name` varchar(100) DEFAULT NULL,
  `auth_secret_enc` varchar(1024) DEFAULT NULL,
  `card_json` longtext,
  `card_signed` tinyint NOT NULL DEFAULT '0',
  `signature_verified` tinyint NOT NULL DEFAULT '0',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `last_error` varchar(500) DEFAULT NULL,
  `last_checked_at` datetime(3) DEFAULT NULL,
  `created_by` bigint NOT NULL DEFAULT '0',
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_a2a_remote_agents_ws` (`workspace_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `a2a_tasks` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `task_id` varchar(64) NOT NULL,
  `context_id` varchar(64) NOT NULL,
  `message_id` varchar(128) DEFAULT NULL,
  `target_type` varchar(16) NOT NULL,
  `target_id` bigint NOT NULL,
  `session_id` bigint DEFAULT NULL,
  `run_id` bigint DEFAULT NULL,
  `workflow_run_id` bigint DEFAULT NULL,
  `status` varchar(32) NOT NULL,
  `input_text` mediumtext,
  `output_text` mediumtext,
  `error_message` varchar(1000) DEFAULT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_a2a_tasks_task_id` (`task_id`),
  UNIQUE KEY `uk_a2a_tasks_ws_message` (`workspace_id`,`message_id`),
  KEY `idx_a2a_tasks_ws_creator_updated` (`workspace_id`,`created_by`,`updated_at`,`id`),
  KEY `idx_a2a_tasks_ws_context` (`workspace_id`,`context_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE `workflow_run_steps`
  ADD COLUMN `remote_agent_id` bigint DEFAULT NULL;
