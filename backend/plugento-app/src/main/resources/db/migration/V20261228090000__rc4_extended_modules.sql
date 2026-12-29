-- rc.4 扩展模块：钉钉/飞书 IM 渠道、组织治理/SCIM、知识库外部连接器密钥、Agent 评测、工作流条件步骤

CREATE TABLE im_channels (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  channel_type VARCHAR(16) NOT NULL,
  channel_key VARCHAR(64) NOT NULL,
  name VARCHAR(100) NOT NULL,
  default_agent_profile_id BIGINT NULL,
  config_json TEXT NOT NULL,
  secret_enc TEXT NULL,
  enabled TINYINT(1) NOT NULL DEFAULT 1,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_im_channels_key (channel_key),
  KEY idx_im_channels_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_conversations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  channel_id BIGINT NOT NULL,
  external_user_id VARCHAR(255) NOT NULL,
  user_id BIGINT NOT NULL,
  session_id BIGINT NULL,
  agent_profile_id BIGINT NULL,
  last_run_id BIGINT NULL,
  reply_target VARCHAR(1000) NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_im_conversations_user (channel_id, external_user_id),
  KEY idx_im_conversations_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_inbound_messages (
  id BIGINT NOT NULL AUTO_INCREMENT,
  channel_id BIGINT NOT NULL,
  msg_id VARCHAR(128) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_im_inbound_msg (channel_id, msg_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_confirmations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  task_id VARCHAR(64) NOT NULL,
  channel_id BIGINT NOT NULL,
  workspace_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  external_user_id VARCHAR(255) NOT NULL,
  session_id BIGINT NOT NULL,
  run_id BIGINT NOT NULL,
  step_id BIGINT NOT NULL,
  tool_name VARCHAR(255) NOT NULL,
  arguments_preview VARCHAR(1000) NULL,
  status VARCHAR(16) NOT NULL,
  expires_at DATETIME(3) NOT NULL,
  decided_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_im_confirmations_task (task_id),
  KEY idx_im_confirmations_pending (channel_id, external_user_id, status),
  KEY idx_im_confirmations_run (run_id, status),
  KEY idx_im_confirmations_expires (status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE org_units (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  external_id VARCHAR(128) NULL,
  name VARCHAR(120) NOT NULL,
  parent_id BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_org_units_ext (workspace_id, external_id),
  KEY idx_org_units_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE org_unit_members (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  org_unit_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_org_unit_member (org_unit_id, user_id),
  KEY idx_org_unit_members_user (workspace_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE org_scim_tokens (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  token_hash CHAR(64) NOT NULL,
  token_prefix VARCHAR(16) NOT NULL,
  enabled TINYINT(1) NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  last_used_at DATETIME(3) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_org_scim_token_hash (token_hash),
  KEY idx_org_scim_tokens_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE org_policy_templates (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(120) NOT NULL,
  description VARCHAR(500) NULL,
  settings_json TEXT NOT NULL,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_org_policy_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE knowledge_sources ADD COLUMN secrets_enc TEXT NULL;

CREATE TABLE eval_datasets (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(120) NOT NULL,
  description VARCHAR(500) NULL,
  agent_profile_id BIGINT NOT NULL,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_eval_datasets_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE eval_cases (
  id BIGINT NOT NULL AUTO_INCREMENT,
  dataset_id BIGINT NOT NULL,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(120) NOT NULL,
  input_text TEXT NOT NULL,
  expected_text TEXT NOT NULL,
  match_mode VARCHAR(16) NOT NULL DEFAULT 'CONTAINS',
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_eval_cases_dataset (workspace_id, dataset_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE eval_runs (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  dataset_id BIGINT NOT NULL,
  agent_profile_id BIGINT NOT NULL,
  triggered_by BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL,
  total_cases INT NOT NULL DEFAULT 0,
  passed_cases INT NOT NULL DEFAULT 0,
  avg_latency_ms BIGINT NULL,
  error_message VARCHAR(1000) NULL,
  created_at DATETIME(3) NOT NULL,
  started_at DATETIME(3) NULL,
  finished_at DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_eval_runs_ws (workspace_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE eval_results (
  id BIGINT NOT NULL AUTO_INCREMENT,
  run_id BIGINT NOT NULL,
  case_id BIGINT NOT NULL,
  case_name VARCHAR(120) NOT NULL,
  input_text TEXT NOT NULL,
  expected_text TEXT NOT NULL,
  actual_text MEDIUMTEXT NULL,
  passed TINYINT(1) NOT NULL DEFAULT 0,
  latency_ms BIGINT NOT NULL DEFAULT 0,
  error_message VARCHAR(1000) NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_eval_results_run (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE workflow_run_steps
  ADD COLUMN condition_text VARCHAR(500) NULL,
  ADD COLUMN true_step INT NULL,
  ADD COLUMN false_step INT NULL;
