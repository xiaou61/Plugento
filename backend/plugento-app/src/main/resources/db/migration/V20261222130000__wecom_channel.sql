CREATE TABLE wecom_channels (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  channel_key VARCHAR(64) NOT NULL,
  name VARCHAR(100) NOT NULL,
  provider_id BIGINT NOT NULL,
  default_agent_profile_id BIGINT NULL,
  callback_token_enc TEXT NOT NULL,
  encoding_aes_key_enc TEXT NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_wecom_channels_key (channel_key),
  KEY idx_wecom_channels_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE channel_conversations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  channel_id BIGINT NOT NULL,
  external_user_id VARCHAR(255) NOT NULL,
  user_id BIGINT NOT NULL,
  session_id BIGINT NULL,
  agent_profile_id BIGINT NULL,
  last_run_id BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_channel_conversations_user (channel_id, external_user_id),
  KEY idx_channel_conversations_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE channel_inbound_messages (
  id BIGINT NOT NULL AUTO_INCREMENT,
  channel_id BIGINT NOT NULL,
  msg_id VARCHAR(128) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_channel_inbound_msg (channel_id, msg_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE channel_confirmations (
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
  UNIQUE KEY uk_channel_confirmations_task (task_id),
  KEY idx_channel_confirmations_pending (channel_id, external_user_id, status),
  KEY idx_channel_confirmations_run (run_id, status),
  KEY idx_channel_confirmations_expires (status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
