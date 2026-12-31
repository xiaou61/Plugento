-- 0.0.2-rc.2 Agentic 安全 2.0（ADR-0103）：安全事件中心、工具指纹（rug-pull）、记忆投毒防护与来源标记
ALTER TABLE `agent_memories`
  ADD COLUMN `source` varchar(16) NOT NULL DEFAULT 'USER';

CREATE TABLE `agentic_security_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `event_type` varchar(32) NOT NULL,
  `asi` varchar(8) NOT NULL,
  `severity` varchar(16) NOT NULL,
  `title` varchar(255) NOT NULL,
  `detail_json` text,
  `run_id` bigint DEFAULT NULL,
  `session_id` bigint DEFAULT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'OPEN',
  `acked_by` bigint DEFAULT NULL,
  `acked_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_agentic_security_events_ws_time` (`workspace_id`,`created_at`),
  KEY `idx_agentic_security_events_ws_asi` (`workspace_id`,`asi`),
  KEY `idx_agentic_security_events_ws_status` (`workspace_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agentic_tool_fingerprints` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `tool_name` varchar(160) NOT NULL,
  `extension_id` varchar(160) DEFAULT NULL,
  `trusted_fingerprint` varchar(64) NOT NULL,
  `trusted_description` text,
  `trusted_schema` text,
  `observed_fingerprint` varchar(64) NOT NULL,
  `observed_description` text,
  `observed_schema` text,
  `status` varchar(16) NOT NULL DEFAULT 'TRUSTED',
  `detected_at` datetime(3) DEFAULT NULL,
  `reviewed_by` bigint DEFAULT NULL,
  `reviewed_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agentic_tool_fp_ws_tool` (`workspace_id`,`tool_name`),
  KEY `idx_agentic_tool_fp_ws_status` (`workspace_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agent_memory_reviews` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `memory_id` bigint DEFAULT NULL,
  `change_type` varchar(16) NOT NULL,
  `title` varchar(200) NOT NULL,
  `content` text NOT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `source` varchar(16) NOT NULL DEFAULT 'USER',
  `source_session_id` bigint DEFAULT NULL,
  `requested_by` bigint NOT NULL,
  `state` varchar(16) NOT NULL DEFAULT 'PENDING',
  `reviewed_by` bigint DEFAULT NULL,
  `reviewed_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_agent_memory_reviews_ws_state` (`workspace_id`,`state`),
  KEY `idx_agent_memory_reviews_ws_memory` (`workspace_id`,`memory_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
