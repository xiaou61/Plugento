-- 知识库 Wiki 知识编译（ADR-0065）：Wiki 页面与修订快照

CREATE TABLE knowledge_wiki_pages (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_id BIGINT NOT NULL,
  slug VARCHAR(120) NOT NULL,
  title VARCHAR(200) NOT NULL,
  content_md MEDIUMTEXT NOT NULL,
  source_refs_json TEXT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED',
  version_no INT NOT NULL DEFAULT 1,
  created_by BIGINT NULL,
  updated_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_knowledge_wiki_pages_slug (kb_id, slug),
  KEY idx_knowledge_wiki_pages_ws (workspace_id, kb_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE knowledge_wiki_page_revisions (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  kb_id BIGINT NOT NULL,
  page_id BIGINT NOT NULL,
  version_no INT NOT NULL,
  title VARCHAR(200) NOT NULL,
  content_md MEDIUMTEXT NOT NULL,
  source_refs_json TEXT NULL,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_knowledge_wiki_revisions (page_id, version_no),
  KEY idx_knowledge_wiki_revisions_ws (workspace_id, page_id, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
