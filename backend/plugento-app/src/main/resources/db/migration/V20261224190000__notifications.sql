-- rc.3 站内通知中心与聊天消息撤回/编辑（通知表；撤回/编辑复用 session_events payload）
CREATE TABLE notifications (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  type VARCHAR(32) NOT NULL,
  title VARCHAR(200) NOT NULL,
  content VARCHAR(1000) NOT NULL,
  session_id BIGINT NULL,
  event_id BIGINT NULL,
  actor_id BIGINT NULL,
  read_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_notifications_user (user_id, read_at, id),
  KEY idx_notifications_ws (workspace_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
