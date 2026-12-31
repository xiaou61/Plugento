-- 0.0.2-rc.1 评测中心 2.0（ADR-0095）：性能基准列 + 坏例标注队列
ALTER TABLE `eval_runs`
  ADD COLUMN `p95_latency_ms` bigint DEFAULT NULL,
  ADD COLUMN `avg_ttft_ms` bigint DEFAULT NULL,
  ADD COLUMN `total_cost` decimal(18,6) DEFAULT NULL;

CREATE TABLE `eval_annotations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `source_type` varchar(16) NOT NULL DEFAULT 'RUN',
  `source_id` bigint NOT NULL,
  `run_id` bigint DEFAULT NULL,
  `title` varchar(200) NOT NULL,
  `input_text` text,
  `actual_text` text,
  `note` text,
  `tags_json` varchar(500) DEFAULT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'OPEN',
  `assignee_id` bigint DEFAULT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_eval_annotations_ws_status` (`workspace_id`,`status`),
  KEY `idx_eval_annotations_source` (`source_type`,`source_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
