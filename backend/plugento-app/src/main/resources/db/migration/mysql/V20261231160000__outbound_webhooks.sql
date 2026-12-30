-- rc.5 出站 Webhook（ADR-0070）：事件订阅 + 投递记录（HMAC-SHA256 签名、重试）
CREATE TABLE outbound_webhooks (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  url VARCHAR(1000) NOT NULL,
  secret_enc VARCHAR(1000) NULL,
  secret_prefix VARCHAR(24) NULL,
  events_json VARCHAR(500) NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  created_by BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_outbound_webhooks_workspace (workspace_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE outbound_webhook_deliveries (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  webhook_id BIGINT NOT NULL,
  event_type VARCHAR(64) NOT NULL,
  event_id VARCHAR(64) NOT NULL,
  payload_json MEDIUMTEXT NOT NULL,
  status VARCHAR(16) NOT NULL,
  attempts INT NOT NULL DEFAULT 0,
  response_status INT NULL,
  last_error VARCHAR(500) NULL,
  next_attempt_at DATETIME(3) NULL,
  delivered_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_outbound_deliveries_due (status, next_attempt_at),
  KEY idx_outbound_deliveries_webhook (workspace_id, webhook_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
