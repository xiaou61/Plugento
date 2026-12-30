-- 开放平台（ADR-0085）：OAuth2 应用与访问令牌、应用级 API Key、网页嵌入应用与访客会话映射

CREATE TABLE oauth_clients (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  client_id VARCHAR(64) NOT NULL,
  secret_prefix VARCHAR(24) NOT NULL,
  secret_hash CHAR(64) NOT NULL,
  scopes_json VARCHAR(200) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL,
  last_used_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_oauth_clients_client_id (client_id),
  KEY idx_oauth_clients_workspace (workspace_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE oauth_access_tokens (
  id BIGINT NOT NULL AUTO_INCREMENT,
  client_id BIGINT NOT NULL,
  workspace_id BIGINT NOT NULL,
  token_prefix VARCHAR(24) NOT NULL,
  token_hash CHAR(64) NOT NULL,
  scopes_json VARCHAR(200) NULL,
  expires_at DATETIME(3) NOT NULL,
  revoked_at DATETIME(3) NULL,
  last_used_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_oauth_access_tokens_hash (token_hash),
  KEY idx_oauth_access_tokens_client (client_id),
  KEY idx_oauth_access_tokens_workspace (workspace_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE app_api_keys (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  key_prefix VARCHAR(24) NOT NULL,
  key_hash CHAR(64) NOT NULL,
  agent_profile_id BIGINT NULL,
  scopes_json VARCHAR(200) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  expires_at DATETIME(3) NULL,
  last_used_at DATETIME(3) NULL,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_app_api_keys_hash (key_hash),
  KEY idx_app_api_keys_workspace (workspace_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE embed_apps (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  public_key VARCHAR(64) NOT NULL,
  agent_profile_id BIGINT NOT NULL,
  title VARCHAR(120) NOT NULL,
  allowed_origins_json TEXT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_embed_apps_public_key (public_key),
  KEY idx_embed_apps_workspace (workspace_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE embed_conversations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  embed_app_id BIGINT NOT NULL,
  workspace_id BIGINT NOT NULL,
  visitor_id VARCHAR(64) NOT NULL,
  session_id BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_embed_conversations_visitor (embed_app_id, visitor_id),
  KEY idx_embed_conversations_session (session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
