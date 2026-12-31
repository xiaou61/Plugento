-- 0.0.2-rc.1 运行异常巡检（ADR-0089）：业务库模块自有表，按 (run_id, rule) 幂等重扫
CREATE TABLE `run_anomalies` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint NOT NULL,
  `rule` varchar(32) NOT NULL,
  `severity` varchar(16) NOT NULL,
  `summary` varchar(255) NOT NULL,
  `evidence_json` text,
  `detected_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_run_anomalies_run_rule` (`run_id`,`rule`),
  KEY `idx_run_anomalies_ws_time` (`workspace_id`,`detected_at`),
  KEY `idx_run_anomalies_rule_time` (`workspace_id`,`rule`,`detected_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
