-- 0.0.2-rc.2 Agent 身份与按次授权（ADR-0104）：工作负载身份密钥、按次授权策略与提案、Token Exchange 委托记录
CREATE TABLE `agent_identities` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `subject_type` varchar(16) NOT NULL DEFAULT 'AGENT',
  `subject_id` bigint NOT NULL DEFAULT '0',
  `subject_name` varchar(100) NOT NULL DEFAULT '',
  `kid` varchar(64) NOT NULL,
  `algorithm` varchar(16) NOT NULL DEFAULT 'ES256',
  `public_key_jwk` text NOT NULL,
  `private_key_enc` text NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE',
  `created_at` datetime(3) NOT NULL,
  `rotated_at` datetime(3) DEFAULT NULL,
  `retired_at` datetime(3) DEFAULT NULL,
  `last_used_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_identities_kid` (`kid`),
  KEY `idx_agent_identities_ws_subject` (`workspace_id`,`subject_type`,`subject_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agent_auth_policies` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `tool_pattern` varchar(200) NOT NULL,
  `agent_profile_id` bigint NOT NULL DEFAULT '0',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_agent_auth_policies_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agent_auth_proposals` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint NOT NULL,
  `session_id` bigint DEFAULT NULL,
  `step_id` bigint NOT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `user_id` bigint DEFAULT NULL,
  `tool_name` varchar(200) NOT NULL,
  `operation_summary` varchar(255) NOT NULL DEFAULT '',
  `arguments_hash` char(64) NOT NULL,
  `arguments_summary` varchar(1000) NOT NULL DEFAULT '',
  `status` varchar(16) NOT NULL DEFAULT 'PENDING',
  `delegation_json` varchar(1000) NOT NULL DEFAULT '{}',
  `token_hash` char(64) DEFAULT NULL,
  `token_prefix` varchar(24) DEFAULT NULL,
  `token_expires_at` datetime(3) DEFAULT NULL,
  `decided_by` bigint DEFAULT NULL,
  `decided_at` datetime(3) DEFAULT NULL,
  `consumed_at` datetime(3) DEFAULT NULL,
  `expires_at` datetime(3) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_agent_auth_proposals_ws` (`workspace_id`,`created_at`),
  KEY `idx_agent_auth_proposals_run` (`run_id`,`step_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE `oauth_access_tokens`
  ADD COLUMN `delegation_json` varchar(1000) DEFAULT NULL;
