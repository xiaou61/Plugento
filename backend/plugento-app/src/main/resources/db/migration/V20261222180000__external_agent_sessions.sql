CREATE TABLE external_agent_sessions (
  session_id BIGINT NOT NULL,
  workspace_id BIGINT NOT NULL,
  runtime_key VARCHAR(64) NOT NULL,
  acp_session_id VARCHAR(191) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (session_id),
  KEY idx_external_agent_sessions_workspace (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
