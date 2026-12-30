-- 归档基线：rc.4 全量 schema（ADR-0063）
-- 由 scripts/archive-rc.sh 从 db/archive/rc.1..rc.4/mysql/ 的增量迁移重放生成，请勿手改。
-- 基线版本 20261227000000 位于上一 RC 最后增量与本 RC 首个增量之间：
-- 新装按序执行本基线 + 后续增量；已在上一 RC 的库升级时本基线按 out-of-order 忽略（见 ADR-0063）。

CREATE TABLE `acl_entries` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `resource_type` varchar(32) NOT NULL,
  `resource_id` bigint NOT NULL,
  `subject_type` varchar(16) NOT NULL,
  `subject_id` varchar(64) NOT NULL,
  `permission` varchar(32) NOT NULL,
  `effect` varchar(8) NOT NULL,
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_acl_entry` (`resource_type`,`resource_id`,`subject_type`,`subject_id`,`permission`),
  KEY `idx_acl_resource` (`resource_type`,`resource_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agent_memories` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `user_id` bigint DEFAULT NULL,
  `title` varchar(200) NOT NULL,
  `content` text NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE',
  `source_session_id` bigint DEFAULT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_agent_memories_lookup` (`workspace_id`,`status`,`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agent_profiles` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `icon` varchar(255) DEFAULT NULL,
  `avatar_style_json` json DEFAULT NULL,
  `description` varchar(500) DEFAULT NULL,
  `category` varchar(64) NOT NULL DEFAULT '通用',
  `runtime_kind` varchar(64) NOT NULL DEFAULT 'NATIVE',
  `system_prompt` text NOT NULL,
  `prompt_template_id` bigint DEFAULT NULL,
  `prompt_version_no` int DEFAULT NULL,
  `prompt_variables_json` json DEFAULT NULL,
  `model_profile_id` bigint DEFAULT NULL,
  `harness_extension_id` bigint DEFAULT NULL,
  `allowed_tools_json` json DEFAULT NULL,
  `skill_keys_json` json DEFAULT NULL,
  `plugin_keys_json` json DEFAULT NULL,
  `knowledge_base_keys_json` json DEFAULT NULL,
  `confirmation_policy_json` json DEFAULT NULL,
  `is_default` tinyint NOT NULL DEFAULT '0',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_agent_profiles_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agent_runtimes` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `runtime_key` varchar(64) NOT NULL,
  `name` varchar(120) NOT NULL,
  `icon` varchar(255) DEFAULT NULL,
  `category` varchar(60) DEFAULT NULL,
  `description` varchar(500) DEFAULT NULL,
  `protocol` varchar(32) NOT NULL DEFAULT 'ACP',
  `command_json` text NOT NULL,
  `env_json` text,
  `secret_env_enc` text,
  `sandbox_mode` varchar(16) NOT NULL DEFAULT 'LOCAL',
  `sandbox_image` varchar(255) DEFAULT NULL,
  `permission_mode` varchar(24) NOT NULL DEFAULT 'WORKSPACE_WRITE',
  `enabled` tinyint(1) NOT NULL DEFAULT '0',
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_runtimes_workspace_key` (`workspace_id`,`runtime_key`),
  KEY `idx_agent_runtimes_workspace_enabled` (`workspace_id`,`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agent_token_quotas` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `agent_profile_id` bigint NOT NULL,
  `scope` varchar(16) NOT NULL COMMENT 'SHARED=全站共享；USER=每用户默认/单用户覆盖',
  `user_id` bigint NOT NULL DEFAULT '0' COMMENT '0=共享或用户默认；>0=指定用户覆盖',
  `window_type` varchar(16) NOT NULL COMMENT 'FIVE_HOUR / WEEKLY / MONTHLY',
  `limit_m` decimal(12,3) NOT NULL COMMENT '限额（单位 M，百万 tokens）',
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_token_quotas` (`workspace_id`,`agent_profile_id`,`scope`,`user_id`,`window_type`),
  KEY `idx_agent_token_quotas_agent` (`workspace_id`,`agent_profile_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `audit_logs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `actor_id` bigint DEFAULT NULL,
  `actor_username` varchar(64) DEFAULT NULL,
  `actor_display_name` varchar(100) DEFAULT NULL,
  `actor_role` varchar(16) DEFAULT NULL,
  `action` varchar(64) NOT NULL,
  `description` varchar(255) NOT NULL,
  `http_method` varchar(8) DEFAULT NULL,
  `path` varchar(500) DEFAULT NULL,
  `request_json` text,
  `changes_json` text,
  `target_type` varchar(64) DEFAULT NULL,
  `target_id` varchar(128) DEFAULT NULL,
  `status_code` int DEFAULT NULL,
  `success` tinyint NOT NULL DEFAULT '1',
  `error_message` varchar(500) DEFAULT NULL,
  `ip` varchar(64) DEFAULT NULL,
  `user_agent` varchar(500) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_audit_logs_ws_time` (`workspace_id`,`created_at`),
  KEY `idx_audit_logs_ws_actor` (`workspace_id`,`actor_id`),
  KEY `idx_audit_logs_ws_action` (`workspace_id`,`action`),
  KEY `idx_audit_logs_ws_target` (`workspace_id`,`target_type`,`target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `auth_sessions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `workspace_id` bigint NOT NULL,
  `token_hash` char(64) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `last_seen_at` datetime(3) NOT NULL,
  `expires_at` datetime(3) NOT NULL,
  `revoked_at` datetime(3) DEFAULT NULL,
  `ip` varchar(64) DEFAULT NULL,
  `user_agent` varchar(500) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_auth_sessions_token` (`token_hash`),
  KEY `idx_auth_sessions_user` (`user_id`),
  KEY `idx_auth_sessions_expires` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `capability_bindings` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `slot` varchar(32) NOT NULL,
  `extension_id` varchar(100) NOT NULL,
  `config_json` json DEFAULT NULL,
  `priority` int NOT NULL DEFAULT '100',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cap_bind_ws_slot_ext` (`workspace_id`,`slot`,`extension_id`),
  KEY `idx_cap_bind_ws_slot` (`workspace_id`,`slot`,`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `channel_confirmations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `task_id` varchar(64) NOT NULL,
  `channel_id` bigint NOT NULL,
  `workspace_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `external_user_id` varchar(255) NOT NULL,
  `session_id` bigint NOT NULL,
  `run_id` bigint NOT NULL,
  `step_id` bigint NOT NULL,
  `tool_name` varchar(255) NOT NULL,
  `arguments_preview` varchar(1000) DEFAULT NULL,
  `status` varchar(16) NOT NULL,
  `expires_at` datetime(3) NOT NULL,
  `decided_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_channel_confirmations_task` (`task_id`),
  KEY `idx_channel_confirmations_pending` (`channel_id`,`external_user_id`,`status`),
  KEY `idx_channel_confirmations_run` (`run_id`,`status`),
  KEY `idx_channel_confirmations_expires` (`status`,`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `channel_conversations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `channel_id` bigint NOT NULL,
  `external_user_id` varchar(255) NOT NULL,
  `user_id` bigint NOT NULL,
  `session_id` bigint DEFAULT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `last_run_id` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_channel_conversations_user` (`channel_id`,`external_user_id`),
  KEY `idx_channel_conversations_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `channel_inbound_messages` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `channel_id` bigint NOT NULL,
  `msg_id` varchar(128) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_channel_inbound_msg` (`channel_id`,`msg_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `embedding_profiles` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `provider_kind` varchar(32) NOT NULL DEFAULT 'openai',
  `base_url` varchar(500) NOT NULL,
  `model` varchar(160) NOT NULL,
  `dimensions` int DEFAULT NULL,
  `api_key_enc` text,
  `is_default` tinyint NOT NULL DEFAULT '1',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_embedding_profiles_ws` (`workspace_id`,`is_default`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `eval_cases` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `dataset_id` bigint NOT NULL,
  `workspace_id` bigint NOT NULL,
  `name` varchar(120) NOT NULL,
  `input_text` text NOT NULL,
  `expected_text` text NOT NULL,
  `match_mode` varchar(16) NOT NULL DEFAULT 'CONTAINS',
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_eval_cases_dataset` (`workspace_id`,`dataset_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `eval_datasets` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(120) NOT NULL,
  `description` varchar(500) DEFAULT NULL,
  `agent_profile_id` bigint NOT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_eval_datasets_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `eval_results` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `run_id` bigint NOT NULL,
  `case_id` bigint NOT NULL,
  `case_name` varchar(120) NOT NULL,
  `input_text` text NOT NULL,
  `expected_text` text NOT NULL,
  `actual_text` mediumtext,
  `passed` tinyint(1) NOT NULL DEFAULT '0',
  `latency_ms` bigint NOT NULL DEFAULT '0',
  `error_message` varchar(1000) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_eval_results_run` (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `eval_runs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `dataset_id` bigint NOT NULL,
  `agent_profile_id` bigint NOT NULL,
  `triggered_by` bigint NOT NULL,
  `status` varchar(16) NOT NULL,
  `total_cases` int NOT NULL DEFAULT '0',
  `passed_cases` int NOT NULL DEFAULT '0',
  `avg_latency_ms` bigint DEFAULT NULL,
  `error_message` varchar(1000) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `started_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_eval_runs_ws` (`workspace_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `event_outbox` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `aggregate_type` varchar(64) NOT NULL,
  `aggregate_id` varchar(64) NOT NULL,
  `event_type` varchar(100) NOT NULL,
  `payload_json` json NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'PENDING',
  `created_at` datetime(3) NOT NULL,
  `sent_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_outbox_status_created` (`status`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `extension_configs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `installation_id` bigint NOT NULL,
  `config_key` varchar(100) NOT NULL,
  `value_enc` varchar(2000) NOT NULL,
  `is_secret` tinyint NOT NULL DEFAULT '0',
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ext_configs_inst_key` (`installation_id`,`config_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `extension_global_configs` (
  `extension_id` varchar(100) NOT NULL,
  `config_key` varchar(100) NOT NULL,
  `value_enc` varchar(2000) NOT NULL,
  `is_secret` tinyint NOT NULL DEFAULT '0',
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`extension_id`,`config_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `extension_install_versions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `installation_id` bigint NOT NULL,
  `version` varchar(32) NOT NULL,
  `manifest_json` json NOT NULL,
  `package_path` varchar(500) NOT NULL,
  `active` tinyint NOT NULL DEFAULT '0',
  `installed_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ext_versions_inst` (`installation_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `extension_installations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `extension_id` varchar(100) NOT NULL,
  `kind` varchar(32) NOT NULL,
  `version` varchar(32) NOT NULL,
  `trust_level` varchar(16) NOT NULL DEFAULT 'community',
  `enabled` tinyint NOT NULL DEFAULT '0',
  `runtime_state` varchar(16) NOT NULL DEFAULT 'STOPPED',
  `installed_by` bigint DEFAULT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ext_inst_ws_ext` (`workspace_id`,`extension_id`),
  KEY `idx_ext_inst_ws_kind` (`workspace_id`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `extension_runtime_settings` (
  `extension_id` varchar(100) NOT NULL,
  `isolation_mode` varchar(16) NOT NULL DEFAULT 'WORKSPACE',
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`extension_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `external_agent_sessions` (
  `session_id` bigint NOT NULL,
  `workspace_id` bigint NOT NULL,
  `runtime_key` varchar(64) NOT NULL,
  `acp_session_id` varchar(191) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`session_id`),
  KEY `idx_external_agent_sessions_workspace` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `external_identities` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `provider_kind` varchar(16) NOT NULL,
  `issuer` varchar(255) NOT NULL,
  `subject` varchar(255) NOT NULL,
  `user_id` bigint NOT NULL,
  `email` varchar(255) DEFAULT NULL,
  `display_name` varchar(255) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `last_login_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_external_identity` (`provider_kind`,`issuer`,`subject`),
  KEY `idx_external_identity_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `files` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `session_id` bigint DEFAULT NULL,
  `run_id` bigint DEFAULT NULL,
  `kind` varchar(16) NOT NULL,
  `name` varchar(255) NOT NULL,
  `mime_type` varchar(128) DEFAULT NULL,
  `size` bigint NOT NULL,
  `sha256` char(64) DEFAULT NULL,
  `storage_key` varchar(128) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_files_storage_key` (`storage_key`),
  KEY `idx_files_session` (`session_id`),
  KEY `idx_files_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `html_widgets` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `session_id` bigint NOT NULL,
  `run_id` bigint DEFAULT NULL,
  `name` varchar(120) NOT NULL,
  `version` int NOT NULL,
  `html` mediumtext NOT NULL,
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_html_widgets_session` (`session_id`,`name`,`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `im_channels` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `channel_type` varchar(16) NOT NULL,
  `channel_key` varchar(64) NOT NULL,
  `name` varchar(100) NOT NULL,
  `default_agent_profile_id` bigint DEFAULT NULL,
  `config_json` text NOT NULL,
  `secret_enc` text,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_im_channels_key` (`channel_key`),
  KEY `idx_im_channels_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `im_confirmations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `task_id` varchar(64) NOT NULL,
  `channel_id` bigint NOT NULL,
  `workspace_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `external_user_id` varchar(255) NOT NULL,
  `session_id` bigint NOT NULL,
  `run_id` bigint NOT NULL,
  `step_id` bigint NOT NULL,
  `tool_name` varchar(255) NOT NULL,
  `arguments_preview` varchar(1000) DEFAULT NULL,
  `status` varchar(16) NOT NULL,
  `expires_at` datetime(3) NOT NULL,
  `decided_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_im_confirmations_task` (`task_id`),
  KEY `idx_im_confirmations_pending` (`channel_id`,`external_user_id`,`status`),
  KEY `idx_im_confirmations_run` (`run_id`,`status`),
  KEY `idx_im_confirmations_expires` (`status`,`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `im_conversations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `channel_id` bigint NOT NULL,
  `external_user_id` varchar(255) NOT NULL,
  `user_id` bigint NOT NULL,
  `session_id` bigint DEFAULT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `last_run_id` bigint DEFAULT NULL,
  `reply_target` varchar(1000) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_im_conversations_user` (`channel_id`,`external_user_id`),
  KEY `idx_im_conversations_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `im_inbound_messages` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `channel_id` bigint NOT NULL,
  `msg_id` varchar(128) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_im_inbound_msg` (`channel_id`,`msg_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_api_tokens` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `token_prefix` varchar(24) NOT NULL,
  `token_hash` char(64) NOT NULL,
  `kb_keys_json` text,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `expires_at` datetime(3) DEFAULT NULL,
  `last_used_at` datetime(3) DEFAULT NULL,
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_knowledge_api_tokens_hash` (`token_hash`),
  KEY `idx_knowledge_api_tokens_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_bases` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `kb_key` varchar(64) NOT NULL,
  `name` varchar(100) NOT NULL,
  `description` varchar(500) DEFAULT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  `embedding_profile_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_knowledge_bases_key` (`workspace_id`,`kb_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_chunks` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `kb_id` bigint NOT NULL,
  `document_id` bigint NOT NULL,
  `ordinal` int NOT NULL,
  `text` text NOT NULL,
  `token_count` int NOT NULL DEFAULT '0',
  `anchor` varchar(255) DEFAULT NULL,
  `content_hash` char(64) DEFAULT NULL,
  `embedding` longblob,
  `embedding_model` varchar(100) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `parent_text` text,
  `heading_path` varchar(500) DEFAULT NULL,
  `embedding_profile_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_knowledge_chunks_doc` (`workspace_id`,`document_id`,`ordinal`),
  KEY `idx_knowledge_chunks_kb` (`workspace_id`,`kb_id`),
  KEY `idx_knowledge_chunks_embedding` (`workspace_id`,`kb_id`,`embedding_profile_id`,`id`),
  FULLTEXT KEY `ft_knowledge_chunks_text` (`text`) /*!50100 WITH PARSER `ngram` */ 
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_documents` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `kb_id` bigint NOT NULL,
  `name` varchar(255) NOT NULL,
  `mime_type` varchar(100) DEFAULT NULL,
  `size_bytes` bigint NOT NULL DEFAULT '0',
  `checksum_sha256` char(64) DEFAULT NULL,
  `stored_path` varchar(500) DEFAULT NULL,
  `status` varchar(24) NOT NULL,
  `error_message` varchar(1000) DEFAULT NULL,
  `chunk_count` int NOT NULL DEFAULT '0',
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  `indexed_at` datetime(3) DEFAULT NULL,
  `embedding_profile_id` bigint DEFAULT NULL,
  `embedding_model` varchar(160) DEFAULT NULL,
  `source_id` bigint DEFAULT NULL,
  `external_id` varchar(255) DEFAULT NULL,
  `source_url` varchar(1000) DEFAULT NULL,
  `source_updated_at` datetime(3) DEFAULT NULL,
  `tags_json` text,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_knowledge_documents_source` (`workspace_id`,`kb_id`,`source_id`,`external_id`),
  KEY `idx_knowledge_documents_kb` (`workspace_id`,`kb_id`,`status`),
  KEY `idx_knowledge_documents_checksum` (`workspace_id`,`checksum_sha256`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_eval_runs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `set_id` bigint NOT NULL,
  `mode` tinyint NOT NULL DEFAULT '0',
  `top_k` int NOT NULL DEFAULT '5',
  `total` int NOT NULL DEFAULT '0',
  `top1_accuracy` double NOT NULL DEFAULT '0',
  `recall` double NOT NULL DEFAULT '0',
  `mrr` double NOT NULL DEFAULT '0',
  `detail_json` mediumtext,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_knowledge_eval_runs_set` (`workspace_id`,`set_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_eval_sets` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `kb_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `cases_json` text NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_knowledge_eval_sets_kb` (`workspace_id`,`kb_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_retrieval_logs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `kb_ids_json` varchar(500) NOT NULL,
  `source` varchar(16) NOT NULL,
  `run_id` bigint DEFAULT NULL,
  `session_id` bigint DEFAULT NULL,
  `query` varchar(500) NOT NULL,
  `mode` tinyint NOT NULL DEFAULT '0',
  `candidates` int NOT NULL DEFAULT '0',
  `judged` int NOT NULL DEFAULT '0',
  `hits` int NOT NULL DEFAULT '0',
  `top_score` double NOT NULL DEFAULT '0',
  `rounds` tinyint NOT NULL DEFAULT '0',
  `latency_ms` int NOT NULL DEFAULT '0',
  `no_hit` tinyint NOT NULL DEFAULT '0',
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_knowledge_retrieval_logs_ws` (`workspace_id`,`created_at`),
  KEY `idx_knowledge_retrieval_logs_no_hit` (`workspace_id`,`no_hit`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_source_runs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `source_id` bigint NOT NULL,
  `trigger_type` varchar(16) NOT NULL,
  `status` varchar(16) NOT NULL,
  `synced` int NOT NULL DEFAULT '0',
  `skipped` int NOT NULL DEFAULT '0',
  `archived` int NOT NULL DEFAULT '0',
  `error` varchar(1000) DEFAULT NULL,
  `started_at` datetime(3) NOT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_knowledge_source_runs` (`workspace_id`,`source_id`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `knowledge_sources` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `kb_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `connector_type` varchar(32) NOT NULL,
  `config_json` text NOT NULL,
  `status` varchar(32) NOT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `last_sync_at` datetime(3) DEFAULT NULL,
  `last_synced_count` int NOT NULL DEFAULT '0',
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  `secrets_enc` text,
  `sync_interval_minutes` int NOT NULL DEFAULT '0',
  `next_sync_at` datetime(3) DEFAULT NULL,
  `cursor_json` text,
  PRIMARY KEY (`id`),
  KEY `idx_knowledge_sources_kb` (`workspace_id`,`kb_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `llm_profiles` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `provider_kind` varchar(32) NOT NULL,
  `base_url` varchar(500) NOT NULL,
  `model` varchar(128) NOT NULL,
  `context_window` int NOT NULL DEFAULT '128000',
  `api_key_enc` varchar(1000) DEFAULT NULL,
  `extra_json` json DEFAULT NULL,
  `is_default` tinyint NOT NULL DEFAULT '0',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_llm_profiles_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `memberships` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `role` varchar(16) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_memberships_ws_user` (`workspace_id`,`user_id`),
  KEY `idx_memberships_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `messages` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` bigint NOT NULL,
  `role` varchar(16) NOT NULL,
  `content` longtext NOT NULL,
  `run_id` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_messages_session` (`session_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `notifications` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `type` varchar(32) NOT NULL,
  `title` varchar(200) NOT NULL,
  `content` varchar(1000) NOT NULL,
  `session_id` bigint DEFAULT NULL,
  `event_id` bigint DEFAULT NULL,
  `actor_id` bigint DEFAULT NULL,
  `read_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_notifications_user` (`user_id`,`read_at`,`id`),
  KEY `idx_notifications_ws` (`workspace_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `org_policy_templates` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(120) NOT NULL,
  `description` varchar(500) DEFAULT NULL,
  `settings_json` text NOT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_org_policy_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `org_scim_tokens` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `token_hash` char(64) NOT NULL,
  `token_prefix` varchar(16) NOT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `last_used_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_org_scim_token_hash` (`token_hash`),
  KEY `idx_org_scim_tokens_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `org_unit_members` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `org_unit_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_org_unit_member` (`org_unit_id`,`user_id`),
  KEY `idx_org_unit_members_user` (`workspace_id`,`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `org_units` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `external_id` varchar(128) DEFAULT NULL,
  `name` varchar(120) NOT NULL,
  `parent_id` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_org_units_ext` (`workspace_id`,`external_id`),
  KEY `idx_org_units_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `prompt_template_versions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `template_id` bigint NOT NULL,
  `version_no` int NOT NULL,
  `content` mediumtext NOT NULL,
  `variables_json` json DEFAULT NULL,
  `change_note` varchar(500) DEFAULT NULL,
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_prompt_versions_template_no` (`template_id`,`version_no`),
  KEY `idx_prompt_versions_ws_template` (`workspace_id`,`template_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `prompt_templates` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `template_key` varchar(100) NOT NULL,
  `name` varchar(120) NOT NULL,
  `description` varchar(500) DEFAULT NULL,
  `category` varchar(50) NOT NULL DEFAULT '通用',
  `tags_json` json DEFAULT NULL,
  `content` mediumtext NOT NULL,
  `variables_json` json DEFAULT NULL,
  `current_version` int NOT NULL DEFAULT '1',
  `published_version` int DEFAULT NULL,
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_prompt_templates_ws_key` (`workspace_id`,`template_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `refresh_tokens` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `token_hash` char(64) NOT NULL,
  `family_id` char(36) NOT NULL,
  `expires_at` datetime(3) NOT NULL,
  `revoked_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_refresh_tokens_hash` (`token_hash`),
  KEY `idx_refresh_tokens_user` (`user_id`),
  KEY `idx_refresh_tokens_family` (`family_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `run_feedback` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `rating` varchar(16) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_run_feedback_run_user` (`run_id`,`user_id`),
  KEY `idx_run_feedback_workspace` (`workspace_id`,`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `run_knowledge_citations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint NOT NULL,
  `session_id` bigint NOT NULL,
  `kb_id` bigint NOT NULL,
  `document_id` bigint NOT NULL,
  `chunk_id` bigint NOT NULL,
  `rank_no` int NOT NULL,
  `score` double NOT NULL DEFAULT '0',
  `document_name_snapshot` varchar(255) NOT NULL,
  `anchor_snapshot` varchar(255) DEFAULT NULL,
  `snippet_snapshot` varchar(2000) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `kb_name_snapshot` varchar(100) DEFAULT NULL,
  `source_url` varchar(1000) DEFAULT NULL,
  `chunk_hash` char(64) DEFAULT NULL,
  `document_checksum` char(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_run_knowledge_citations_run` (`workspace_id`,`run_id`,`rank_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `run_steps` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `run_id` bigint NOT NULL,
  `seq` int NOT NULL,
  `type` varchar(24) NOT NULL,
  `extension_id` bigint DEFAULT NULL,
  `tool_name` varchar(128) DEFAULT NULL,
  `request_json` json DEFAULT NULL,
  `response_json` json DEFAULT NULL,
  `status` varchar(24) NOT NULL,
  `error_message` varchar(2000) DEFAULT NULL,
  `started_at` datetime(3) NOT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_run_steps_run_seq` (`run_id`,`seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `runs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` bigint NOT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `agent_kind` varchar(64) NOT NULL DEFAULT 'NATIVE',
  `external_runtime_id` bigint DEFAULT NULL,
  `harness_extension_id` bigint DEFAULT NULL,
  `status` varchar(24) NOT NULL,
  `skill_key` varchar(100) DEFAULT NULL,
  `initiator_user_id` bigint DEFAULT NULL,
  `error_code` varchar(64) DEFAULT NULL,
  `error_message` varchar(2000) DEFAULT NULL,
  `prompt_tokens` int DEFAULT NULL,
  `completion_tokens` int DEFAULT NULL,
  `started_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_runs_session` (`session_id`),
  KEY `idx_runs_status` (`status`),
  KEY `idx_runs_session_initiator` (`session_id`,`initiator_user_id`),
  KEY `idx_runs_initiator` (`initiator_user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduled_tasks` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `session_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `cron_expression` varchar(100) NOT NULL,
  `prompt` text NOT NULL,
  `prompt_template_id` bigint DEFAULT NULL,
  `prompt_version_no` int DEFAULT NULL,
  `prompt_variables_json` json DEFAULT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_by` bigint NOT NULL,
  `last_run_at` datetime(3) DEFAULT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_scheduled_tasks_ws_enabled` (`workspace_id`,`enabled`),
  KEY `idx_scheduled_tasks_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `session_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` bigint NOT NULL,
  `run_id` bigint DEFAULT NULL,
  `seq` int NOT NULL DEFAULT '0',
  `type` varchar(32) NOT NULL,
  `payload_json` longtext NOT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_session_events_session` (`session_id`,`id`),
  KEY `idx_session_events_run` (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `session_members` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `role` varchar(16) NOT NULL,
  `invited_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_session_members_session_user` (`session_id`,`user_id`),
  KEY `idx_session_members_user_session` (`user_id`,`session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `session_share_links` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `session_id` bigint NOT NULL,
  `token_hash` char(64) NOT NULL,
  `token_prefix` varchar(16) NOT NULL,
  `created_by` bigint NOT NULL,
  `expires_at` datetime(3) DEFAULT NULL,
  `revoked_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_share_links_token` (`token_hash`),
  KEY `idx_share_links_session` (`session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `session_summaries` (
  `session_id` bigint NOT NULL,
  `workspace_id` bigint NOT NULL,
  `summary` text NOT NULL,
  `covered_until_message_id` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`session_id`),
  KEY `idx_session_summaries_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `sessions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `agent_kind` varchar(64) NOT NULL DEFAULT 'NATIVE',
  `external_runtime_id` bigint DEFAULT NULL,
  `title` varchar(200) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  `context_clear_message_id` bigint DEFAULT NULL,
  `chat_heard_event_id` bigint DEFAULT NULL,
  `parent_session_id` bigint DEFAULT NULL,
  `base_event_id` bigint DEFAULT NULL,
  `branch_status` varchar(16) DEFAULT NULL,
  `merged_at` datetime(3) DEFAULT NULL,
  `branch_token_limit_m` decimal(12,6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_sessions_ws_user` (`workspace_id`,`user_id`),
  KEY `idx_sessions_parent` (`parent_session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `skills` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `extension_id` varchar(100) DEFAULT NULL,
  `skill_key` varchar(100) NOT NULL,
  `name` varchar(100) NOT NULL,
  `description` varchar(500) DEFAULT NULL,
  `prompt_md` text NOT NULL,
  `tool_allowlist_json` json DEFAULT NULL,
  `input_hints_json` json DEFAULT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_skills_ws_key` (`workspace_id`,`skill_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `sso_login_states` (
  `state_hash` char(64) NOT NULL,
  `provider_id` bigint NOT NULL,
  `return_to` varchar(255) NOT NULL,
  `redirect_uri` varchar(500) NOT NULL,
  `code_verifier` varchar(128) DEFAULT NULL,
  `expires_at` datetime(3) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`state_hash`),
  KEY `idx_sso_login_states_expires` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `sso_providers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `provider_key` varchar(64) NOT NULL,
  `kind` varchar(16) NOT NULL,
  `name` varchar(100) NOT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `config_json` text NOT NULL,
  `secret_enc` text,
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sso_providers_key` (`provider_key`),
  KEY `idx_sso_providers_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `trace_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `event_id` varchar(64) NOT NULL,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint DEFAULT NULL,
  `trace_id` varchar(64) NOT NULL,
  `span_id` varchar(32) DEFAULT NULL,
  `seq` int DEFAULT NULL,
  `type` varchar(64) NOT NULL,
  `name` varchar(128) DEFAULT NULL,
  `status` varchar(32) DEFAULT NULL,
  `payload_json` text,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_trace_events_event` (`event_id`),
  KEY `idx_trace_events_run` (`run_id`,`seq`),
  KEY `idx_trace_events_ws_time` (`workspace_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `trace_runs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint NOT NULL,
  `session_id` bigint DEFAULT NULL,
  `trace_id` varchar(64) NOT NULL,
  `status` varchar(32) NOT NULL,
  `model` varchar(128) DEFAULT NULL,
  `prompt_tokens` int DEFAULT NULL,
  `completion_tokens` int DEFAULT NULL,
  `duration_ms` bigint DEFAULT NULL,
  `error_code` varchar(64) DEFAULT NULL,
  `error_message` varchar(1000) DEFAULT NULL,
  `started_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_trace_runs_run` (`run_id`),
  KEY `idx_trace_runs_ws_time` (`workspace_id`,`created_at`),
  KEY `idx_trace_runs_trace` (`trace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `trace_spans` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint DEFAULT NULL,
  `session_id` bigint DEFAULT NULL,
  `trace_id` varchar(64) NOT NULL,
  `span_id` varchar(32) NOT NULL,
  `parent_span_id` varchar(32) DEFAULT NULL,
  `seq` int NOT NULL DEFAULT '0',
  `type` varchar(64) NOT NULL,
  `name` varchar(128) DEFAULT NULL,
  `status` varchar(32) NOT NULL,
  `model` varchar(128) DEFAULT NULL,
  `tool_name` varchar(128) DEFAULT NULL,
  `prompt_tokens` int DEFAULT NULL,
  `completion_tokens` int DEFAULT NULL,
  `started_at` datetime(3) NOT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  `duration_ms` bigint DEFAULT NULL,
  `error_message` varchar(1000) DEFAULT NULL,
  `request_summary` text,
  `response_summary` text,
  `attributes_json` text,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_trace_spans_span` (`span_id`),
  KEY `idx_trace_spans_run_seq` (`run_id`,`seq`),
  KEY `idx_trace_spans_ws_time` (`workspace_id`,`created_at`),
  KEY `idx_trace_spans_trace` (`trace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `usage_records` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint DEFAULT NULL,
  `model` varchar(128) NOT NULL,
  `prompt_tokens` int NOT NULL DEFAULT '0',
  `completion_tokens` int NOT NULL DEFAULT '0',
  `latency_ms` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_usage_ws_time` (`workspace_id`,`created_at`),
  KEY `idx_usage_run` (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `users` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `username` varchar(64) NOT NULL,
  `password_hash` varchar(100) NOT NULL,
  `display_name` varchar(100) NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE',
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_users_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `webhook_triggers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `token_hash` char(64) NOT NULL,
  `token_prefix` varchar(20) NOT NULL,
  `session_id` bigint NOT NULL,
  `prompt` text NOT NULL,
  `prompt_template_id` bigint DEFAULT NULL,
  `prompt_version_no` int DEFAULT NULL,
  `prompt_variables_json` json DEFAULT NULL,
  `rate_limit_per_minute` int DEFAULT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_by` bigint NOT NULL,
  `last_triggered_at` datetime(3) DEFAULT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_webhook_triggers_token_hash` (`token_hash`),
  KEY `idx_webhook_triggers_ws` (`workspace_id`),
  KEY `idx_webhook_triggers_ws_enabled` (`workspace_id`,`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `wecom_channels` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `channel_key` varchar(64) NOT NULL,
  `name` varchar(100) NOT NULL,
  `provider_id` bigint NOT NULL,
  `default_agent_profile_id` bigint DEFAULT NULL,
  `callback_token_enc` text NOT NULL,
  `encoding_aes_key_enc` text NOT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_wecom_channels_key` (`channel_key`),
  KEY `idx_wecom_channels_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `workflow_definitions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(120) NOT NULL,
  `description` varchar(500) DEFAULT NULL,
  `steps_json` text NOT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_workflow_defs_workspace` (`workspace_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `workflow_run_steps` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `run_id` bigint NOT NULL,
  `step_index` int NOT NULL,
  `step_name` varchar(120) NOT NULL,
  `step_type` varchar(32) NOT NULL,
  `agent_profile_id` bigint DEFAULT NULL,
  `prompt_text` text,
  `status` varchar(32) NOT NULL,
  `session_id` bigint DEFAULT NULL,
  `child_run_id` bigint DEFAULT NULL,
  `output_text` mediumtext,
  `error_message` varchar(1000) DEFAULT NULL,
  `started_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  `condition_text` varchar(500) DEFAULT NULL,
  `true_step` int DEFAULT NULL,
  `false_step` int DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_workflow_run_steps_run` (`run_id`,`step_index`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `workflow_runs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `workflow_id` bigint NOT NULL,
  `workflow_name` varchar(120) NOT NULL,
  `triggered_by` bigint NOT NULL,
  `source_session_id` bigint DEFAULT NULL,
  `input_text` text NOT NULL,
  `status` varchar(32) NOT NULL,
  `current_step_index` int NOT NULL DEFAULT '0',
  `error_message` varchar(1000) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_workflow_runs_workspace` (`workspace_id`,`id`),
  KEY `idx_workflow_runs_workflow` (`workspace_id`,`workflow_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `workspace_settings` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `setting_key` varchar(64) NOT NULL,
  `value_json` json NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_workspace_settings_key` (`workspace_id`,`setting_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `workspaces` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(100) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
