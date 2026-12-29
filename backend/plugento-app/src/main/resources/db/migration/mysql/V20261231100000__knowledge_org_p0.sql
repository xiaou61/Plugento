-- 知识库知识组织层 P0（ADR-0064）：上下文索引文本、标签过滤、分块修订、文档摘要/目录、令牌工具范围与限流

ALTER TABLE knowledge_chunks
  ADD COLUMN index_text TEXT NULL;

UPDATE knowledge_chunks SET index_text = text WHERE index_text IS NULL;

ALTER TABLE knowledge_chunks
  ADD FULLTEXT KEY ft_knowledge_chunks_index_text (index_text) /*!50100 WITH PARSER `ngram` */;

ALTER TABLE knowledge_documents
  ADD COLUMN summary TEXT NULL,
  ADD COLUMN toc_json MEDIUMTEXT NULL;

CREATE TABLE knowledge_chunk_revisions (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_id BIGINT NOT NULL,
  document_id BIGINT NOT NULL,
  chunk_id BIGINT NOT NULL,
  revision_no INT NOT NULL,
  text TEXT NOT NULL,
  anchor VARCHAR(255) NULL,
  heading_path VARCHAR(500) NULL,
  parent_text TEXT NULL,
  content_hash CHAR(64) NULL,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_knowledge_chunk_revisions (chunk_id, revision_no),
  KEY idx_knowledge_chunk_revisions_ws (workspace_id, chunk_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE knowledge_api_tokens
  ADD COLUMN tools_json TEXT NULL,
  ADD COLUMN rate_limit_per_minute INT NOT NULL DEFAULT 0;
