-- rc.4 提示词模板库：模板 + 不可变版本 + 运行时引用绑定（ADR-0060）
CREATE TABLE prompt_templates (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  template_key VARCHAR(100) NOT NULL,
  name VARCHAR(120) NOT NULL,
  description VARCHAR(500) NULL,
  category VARCHAR(50) NOT NULL DEFAULT '通用',
  tags_json JSON NULL,
  content MEDIUMTEXT NOT NULL,
  variables_json JSON NULL,
  current_version INT NOT NULL DEFAULT 1,
  published_version INT NULL,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_prompt_templates_ws_key (workspace_id, template_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE prompt_template_versions (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  template_id BIGINT NOT NULL,
  version_no INT NOT NULL,
  content MEDIUMTEXT NOT NULL,
  variables_json JSON NULL,
  change_note VARCHAR(500) NULL,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_prompt_versions_template_no (template_id, version_no),
  KEY idx_prompt_versions_ws_template (workspace_id, template_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE agent_profiles
  ADD COLUMN prompt_template_id BIGINT NULL AFTER system_prompt,
  ADD COLUMN prompt_version_no INT NULL AFTER prompt_template_id,
  ADD COLUMN prompt_variables_json JSON NULL AFTER prompt_version_no;

ALTER TABLE scheduled_tasks
  ADD COLUMN prompt_template_id BIGINT NULL AFTER prompt,
  ADD COLUMN prompt_version_no INT NULL AFTER prompt_template_id,
  ADD COLUMN prompt_variables_json JSON NULL AFTER prompt_version_no;

ALTER TABLE webhook_triggers
  ADD COLUMN prompt_template_id BIGINT NULL AFTER prompt,
  ADD COLUMN prompt_version_no INT NULL AFTER prompt_template_id,
  ADD COLUMN prompt_variables_json JSON NULL AFTER prompt_version_no;
