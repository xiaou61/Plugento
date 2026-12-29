CREATE TABLE knowledge_bases (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_key VARCHAR(64) NOT NULL,
  name VARCHAR(100) NOT NULL,
  description VARCHAR(500) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_knowledge_bases_key (workspace_id, kb_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE knowledge_documents (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_id BIGINT NOT NULL,
  name VARCHAR(255) NOT NULL,
  mime_type VARCHAR(100) NULL,
  size_bytes BIGINT NOT NULL DEFAULT 0,
  checksum_sha256 CHAR(64) NULL,
  stored_path VARCHAR(500) NULL,
  status VARCHAR(24) NOT NULL,
  error_message VARCHAR(1000) NULL,
  chunk_count INT NOT NULL DEFAULT 0,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  indexed_at DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_knowledge_documents_kb (workspace_id, kb_id, status),
  KEY idx_knowledge_documents_checksum (workspace_id, checksum_sha256)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE knowledge_chunks (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_id BIGINT NOT NULL,
  document_id BIGINT NOT NULL,
  ordinal INT NOT NULL,
  text TEXT NOT NULL,
  token_count INT NOT NULL DEFAULT 0,
  anchor VARCHAR(255) NULL,
  content_hash CHAR(64) NULL,
  embedding LONGBLOB NULL,
  embedding_model VARCHAR(100) NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_knowledge_chunks_doc (workspace_id, document_id, ordinal),
  KEY idx_knowledge_chunks_kb (workspace_id, kb_id),
  FULLTEXT KEY ft_knowledge_chunks_text (text) WITH PARSER ngram
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE run_knowledge_citations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  run_id BIGINT NOT NULL,
  session_id BIGINT NOT NULL,
  kb_id BIGINT NOT NULL,
  document_id BIGINT NOT NULL,
  chunk_id BIGINT NOT NULL,
  rank_no INT NOT NULL,
  score DOUBLE NOT NULL DEFAULT 0,
  document_name_snapshot VARCHAR(255) NOT NULL,
  anchor_snapshot VARCHAR(255) NULL,
  snippet_snapshot VARCHAR(2000) NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_run_knowledge_citations_run (workspace_id, run_id, rank_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE embedding_profiles (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  provider_kind VARCHAR(32) NOT NULL DEFAULT 'openai',
  base_url VARCHAR(500) NOT NULL,
  model VARCHAR(160) NOT NULL,
  dimensions INT NULL,
  api_key_enc TEXT NULL,
  is_default TINYINT NOT NULL DEFAULT 1,
  enabled TINYINT NOT NULL DEFAULT 1,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_embedding_profiles_ws (workspace_id, is_default)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
