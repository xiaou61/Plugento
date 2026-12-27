-- rc.4 多 Agent 工作流编排：工作流定义、执行记录与步骤
CREATE TABLE workflow_definitions (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(120) NOT NULL,
  description VARCHAR(500) NULL,
  steps_json TEXT NOT NULL,
  enabled TINYINT(1) NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_workflow_defs_workspace (workspace_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE workflow_runs (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  workflow_id BIGINT NOT NULL,
  workflow_name VARCHAR(120) NOT NULL,
  triggered_by BIGINT NOT NULL,
  input_text TEXT NOT NULL,
  status VARCHAR(32) NOT NULL,
  current_step_index INT NOT NULL DEFAULT 0,
  error_message VARCHAR(1000) NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  finished_at DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_workflow_runs_workspace (workspace_id, id),
  KEY idx_workflow_runs_workflow (workspace_id, workflow_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE workflow_run_steps (
  id BIGINT NOT NULL AUTO_INCREMENT,
  run_id BIGINT NOT NULL,
  step_index INT NOT NULL,
  step_name VARCHAR(120) NOT NULL,
  step_type VARCHAR(32) NOT NULL,
  agent_profile_id BIGINT NULL,
  prompt_text TEXT NULL,
  status VARCHAR(32) NOT NULL,
  session_id BIGINT NULL,
  child_run_id BIGINT NULL,
  output_text MEDIUMTEXT NULL,
  error_message VARCHAR(1000) NULL,
  started_at DATETIME(3) NULL,
  finished_at DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_workflow_run_steps_run (run_id, step_index)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
