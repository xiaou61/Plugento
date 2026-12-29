-- 开放平台个人访问令牌（ADR-0068）：pat_ 前缀、只存 SHA-256 哈希与前缀、scope 与有效期

CREATE TABLE personal_access_tokens (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  token_prefix VARCHAR(24) NOT NULL,
  token_hash CHAR(64) NOT NULL,
  scopes_json VARCHAR(200) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  expires_at DATETIME(3) NULL,
  last_used_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_personal_access_tokens_hash (token_hash),
  KEY idx_personal_access_tokens_user (workspace_id, user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
