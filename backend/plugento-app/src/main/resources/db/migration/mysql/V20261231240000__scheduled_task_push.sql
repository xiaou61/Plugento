-- rc.5 主动推送（ADR-0079）：定时任务结果推送到企业微信/钉钉/飞书 + 推送投递记录
ALTER TABLE scheduled_tasks
  ADD COLUMN push_channel_type VARCHAR(16) NULL AFTER prompt_variables_json,
  ADD COLUMN push_channel_key VARCHAR(64) NULL AFTER push_channel_type,
  ADD COLUMN push_target VARCHAR(128) NULL AFTER push_channel_key;

CREATE TABLE push_deliveries (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  source_type VARCHAR(32) NOT NULL,
  source_id BIGINT NULL,
  channel_type VARCHAR(16) NOT NULL,
  channel_key VARCHAR(64) NOT NULL,
  target VARCHAR(128) NOT NULL,
  content TEXT NOT NULL,
  status VARCHAR(16) NOT NULL,
  attempts INT NOT NULL DEFAULT 0,
  last_error VARCHAR(500) NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_push_deliveries_workspace (workspace_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
