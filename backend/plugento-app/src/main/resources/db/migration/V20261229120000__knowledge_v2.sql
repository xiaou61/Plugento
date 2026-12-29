-- 知识库 v2（ADR-0061）：父段/结构锚点、来源身份、同步记录、检索日志、评测集与访问令牌

ALTER TABLE knowledge_bases
  ADD COLUMN embedding_profile_id BIGINT NULL;

ALTER TABLE knowledge_documents
  ADD COLUMN embedding_profile_id BIGINT NULL,
  ADD COLUMN embedding_model VARCHAR(160) NULL,
  ADD COLUMN source_id BIGINT NULL,
  ADD COLUMN external_id VARCHAR(255) NULL,
  ADD COLUMN source_url VARCHAR(1000) NULL,
  ADD COLUMN source_updated_at DATETIME(3) NULL,
  ADD COLUMN tags_json TEXT NULL,
  ADD UNIQUE KEY uk_knowledge_documents_source (workspace_id, kb_id, source_id, external_id);

ALTER TABLE knowledge_chunks
  ADD COLUMN parent_text TEXT NULL,
  ADD COLUMN heading_path VARCHAR(500) NULL,
  ADD COLUMN embedding_profile_id BIGINT NULL,
  ADD KEY idx_knowledge_chunks_embedding (workspace_id, kb_id, embedding_profile_id, id);

ALTER TABLE run_knowledge_citations
  ADD COLUMN kb_name_snapshot VARCHAR(100) NULL,
  ADD COLUMN source_url VARCHAR(1000) NULL,
  ADD COLUMN chunk_hash CHAR(64) NULL,
  ADD COLUMN document_checksum CHAR(64) NULL;

ALTER TABLE knowledge_sources
  ADD COLUMN sync_interval_minutes INT NOT NULL DEFAULT 0,
  ADD COLUMN next_sync_at DATETIME(3) NULL,
  ADD COLUMN cursor_json TEXT NULL;

CREATE TABLE knowledge_source_runs (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  source_id BIGINT NOT NULL,
  trigger_type VARCHAR(16) NOT NULL,
  status VARCHAR(16) NOT NULL,
  synced INT NOT NULL DEFAULT 0,
  skipped INT NOT NULL DEFAULT 0,
  archived INT NOT NULL DEFAULT 0,
  error VARCHAR(1000) NULL,
  started_at DATETIME(3) NOT NULL,
  finished_at DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_knowledge_source_runs (workspace_id, source_id, started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE knowledge_retrieval_logs (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_ids_json VARCHAR(500) NOT NULL,
  source VARCHAR(16) NOT NULL,
  run_id BIGINT NULL,
  session_id BIGINT NULL,
  query VARCHAR(500) NOT NULL,
  mode TINYINT NOT NULL DEFAULT 0,
  candidates INT NOT NULL DEFAULT 0,
  judged INT NOT NULL DEFAULT 0,
  hits INT NOT NULL DEFAULT 0,
  top_score DOUBLE NOT NULL DEFAULT 0,
  rounds TINYINT NOT NULL DEFAULT 0,
  latency_ms INT NOT NULL DEFAULT 0,
  no_hit TINYINT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_knowledge_retrieval_logs_ws (workspace_id, created_at),
  KEY idx_knowledge_retrieval_logs_no_hit (workspace_id, no_hit, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE knowledge_eval_sets (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  cases_json TEXT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_knowledge_eval_sets_kb (workspace_id, kb_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE knowledge_eval_runs (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  set_id BIGINT NOT NULL,
  mode TINYINT NOT NULL DEFAULT 0,
  top_k INT NOT NULL DEFAULT 5,
  total INT NOT NULL DEFAULT 0,
  top1_accuracy DOUBLE NOT NULL DEFAULT 0,
  recall DOUBLE NOT NULL DEFAULT 0,
  mrr DOUBLE NOT NULL DEFAULT 0,
  detail_json MEDIUMTEXT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_knowledge_eval_runs_set (workspace_id, set_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE knowledge_api_tokens (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  token_prefix VARCHAR(24) NOT NULL,
  token_hash CHAR(64) NOT NULL,
  kb_keys_json TEXT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  expires_at DATETIME(3) NULL,
  last_used_at DATETIME(3) NULL,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_knowledge_api_tokens_hash (token_hash),
  KEY idx_knowledge_api_tokens_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
