-- 每 Agent 多窗口 Token 配额（5 小时 / 周 / 月），支持全站共享、每用户默认与单用户覆盖。
CREATE TABLE agent_token_quotas (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  agent_profile_id BIGINT NOT NULL,
  scope VARCHAR(16) NOT NULL COMMENT 'SHARED=全站共享；USER=每用户默认/单用户覆盖',
  user_id BIGINT NOT NULL DEFAULT 0 COMMENT '0=共享或用户默认；>0=指定用户覆盖',
  window_type VARCHAR(16) NOT NULL COMMENT 'FIVE_HOUR / WEEKLY / MONTHLY',
  limit_m DECIMAL(12,3) NOT NULL COMMENT '限额（单位 M，百万 tokens）',
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_agent_token_quotas (workspace_id, agent_profile_id, scope, user_id, window_type),
  KEY idx_agent_token_quotas_agent (workspace_id, agent_profile_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 现有 Agent 统一授权 1 亿 tokens 月额度（单位 M：100.000）。
INSERT INTO agent_token_quotas
  (workspace_id, agent_profile_id, scope, user_id, window_type, limit_m, created_at, updated_at)
SELECT workspace_id, id, 'SHARED', 0, 'MONTHLY', 100.000, NOW(3), NOW(3) FROM agent_profiles;

ALTER TABLE agent_profiles DROP COLUMN token_quota_m;
