-- rc.3 知识库 Phase 3：企业文档源同步连接器（http-json 源）
CREATE TABLE knowledge_sources (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  connector_type VARCHAR(32) NOT NULL,
  config_json TEXT NOT NULL,
  status VARCHAR(32) NOT NULL,
  last_error VARCHAR(1000) NULL,
  last_sync_at DATETIME(3) NULL,
  last_synced_count INT NOT NULL DEFAULT 0,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_knowledge_sources_kb (workspace_id, kb_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
