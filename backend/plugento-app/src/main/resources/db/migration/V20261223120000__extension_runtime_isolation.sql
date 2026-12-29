CREATE TABLE extension_runtime_settings (
  extension_id VARCHAR(100) NOT NULL,
  isolation_mode VARCHAR(16) NOT NULL DEFAULT 'WORKSPACE',
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (extension_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE extension_global_configs (
  extension_id VARCHAR(100) NOT NULL,
  config_key VARCHAR(100) NOT NULL,
  value_enc VARCHAR(2000) NOT NULL,
  is_secret TINYINT NOT NULL DEFAULT 0,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (extension_id, config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
