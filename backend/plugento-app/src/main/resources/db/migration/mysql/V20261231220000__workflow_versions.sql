-- rc.5 工作流 2.0（ADR-0077）：工作流定义版本历史（创建/更新/回滚各追加一个快照，可回滚到历史版本）
CREATE TABLE workflow_definition_versions (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  workflow_id BIGINT NOT NULL,
  version_no INT NOT NULL,
  name VARCHAR(120) NOT NULL,
  description VARCHAR(500) NULL,
  steps_json TEXT NOT NULL,
  enabled TINYINT(1) NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_workflow_version (workspace_id, workflow_id, version_no),
  KEY idx_workflow_versions_workflow (workspace_id, workflow_id, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
