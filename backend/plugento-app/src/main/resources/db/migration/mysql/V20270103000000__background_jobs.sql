-- 0.0.2-rc.1 统一后台任务中心（ADR-0091）：通用后台任务台账（幂等键 / 退避重试 / 死信 / 手动重跑）
CREATE TABLE `background_jobs` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `job_type` varchar(64) NOT NULL,
  `name` varchar(200) NOT NULL,
  `idempotency_key` varchar(128) DEFAULT NULL,
  `payload_json` text,
  `status` varchar(16) NOT NULL DEFAULT 'PENDING',
  `attempts` int NOT NULL DEFAULT '0',
  `max_attempts` int NOT NULL DEFAULT '3',
  `last_error` varchar(1000) DEFAULT NULL,
  `next_retry_at` datetime(3) DEFAULT NULL,
  `started_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_background_jobs_ws_idem` (`workspace_id`,`idempotency_key`),
  KEY `idx_background_jobs_ws_status` (`workspace_id`,`status`),
  KEY `idx_background_jobs_due` (`status`,`next_retry_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
