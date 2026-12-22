CREATE TABLE sso_providers (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  provider_key VARCHAR(64) NOT NULL,
  kind VARCHAR(16) NOT NULL,
  name VARCHAR(100) NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  config_json TEXT NOT NULL,
  secret_enc TEXT NULL,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sso_providers_key (provider_key),
  KEY idx_sso_providers_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE external_identities (
  id BIGINT NOT NULL AUTO_INCREMENT,
  provider_kind VARCHAR(16) NOT NULL,
  issuer VARCHAR(255) NOT NULL,
  subject VARCHAR(255) NOT NULL,
  user_id BIGINT NOT NULL,
  email VARCHAR(255) NULL,
  display_name VARCHAR(255) NULL,
  created_at DATETIME(3) NOT NULL,
  last_login_at DATETIME(3) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_external_identity (provider_kind, issuer, subject),
  KEY idx_external_identity_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE sso_login_states (
  state_hash CHAR(64) NOT NULL,
  provider_id BIGINT NOT NULL,
  return_to VARCHAR(255) NOT NULL,
  redirect_uri VARCHAR(500) NOT NULL,
  code_verifier VARCHAR(128) NULL,
  expires_at DATETIME(3) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (state_hash),
  KEY idx_sso_login_states_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
