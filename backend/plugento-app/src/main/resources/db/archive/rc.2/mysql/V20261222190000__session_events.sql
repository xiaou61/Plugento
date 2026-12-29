CREATE TABLE session_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  session_id BIGINT NOT NULL,
  run_id BIGINT NULL,
  seq INT NOT NULL DEFAULT 0,
  type VARCHAR(32) NOT NULL,
  payload_json LONGTEXT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_session_events_session (session_id, id),
  KEY idx_session_events_run (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE sessions ADD COLUMN context_clear_message_id BIGINT NULL;
