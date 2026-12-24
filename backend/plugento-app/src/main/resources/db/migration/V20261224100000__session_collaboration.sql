-- rc.3 团队协作会话 Phase A（ADR-0034）：会话共享成员、Run 发起人、Agent 已听聊天水位
-- 约定：时间由应用按 UTC 写入；不建跨表外键，靠唯一键与索引保证。

CREATE TABLE session_members (
  id BIGINT NOT NULL AUTO_INCREMENT,
  session_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  role VARCHAR(16) NOT NULL,
  invited_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_session_members_session_user (session_id, user_id),
  KEY idx_session_members_user_session (user_id, session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE runs ADD COLUMN initiator_user_id BIGINT NULL AFTER skill_key;
UPDATE runs r
SET r.initiator_user_id = COALESCE((SELECT s.user_id FROM sessions s WHERE s.id = r.session_id), 0)
WHERE r.initiator_user_id IS NULL;
ALTER TABLE runs
  ADD KEY idx_runs_session_initiator (session_id, initiator_user_id),
  ADD KEY idx_runs_initiator (initiator_user_id);

ALTER TABLE sessions ADD COLUMN chat_heard_event_id BIGINT NULL AFTER context_clear_message_id;
