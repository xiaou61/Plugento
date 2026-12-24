-- rc.3 交互式沙箱 HTML 产物（版本化 widget，每版保留）
CREATE TABLE html_widgets (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  session_id BIGINT NOT NULL,
  run_id BIGINT NULL,
  name VARCHAR(120) NOT NULL,
  version INT NOT NULL,
  html MEDIUMTEXT NOT NULL,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_html_widgets_session (session_id, name, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
