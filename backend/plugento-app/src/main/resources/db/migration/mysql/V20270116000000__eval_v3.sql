-- 0.0.2-rc.2 评测中心 3.0（ADR-0106）：轨迹指标、模拟用户/环境、在线抽样评测与 A/B 实验
ALTER TABLE `eval_cases`
  ADD COLUMN `expected_tools_json` varchar(1000) DEFAULT NULL,
  ADD COLUMN `follow_ups_json` text,
  ADD COLUMN `mock_responses_json` text;

ALTER TABLE `eval_results`
  ADD COLUMN `trajectory_json` text;

ALTER TABLE `eval_runs`
  ADD COLUMN `tool_accuracy` decimal(6,4) DEFAULT NULL,
  ADD COLUMN `avg_steps` decimal(10,2) DEFAULT NULL,
  ADD COLUMN `redundant_calls` int DEFAULT NULL,
  ADD COLUMN `invalid_tool_rate` decimal(6,4) DEFAULT NULL,
  ADD COLUMN `avg_first_success_step` decimal(10,2) DEFAULT NULL;

CREATE TABLE `eval_online_configs` (
  `workspace_id` bigint NOT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '0',
  `sample_rate` int NOT NULL DEFAULT '10',
  `rubric` varchar(2000) NOT NULL,
  `updated_by` bigint NOT NULL DEFAULT '0',
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `eval_online_samples` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `run_id` bigint NOT NULL,
  `session_id` bigint NOT NULL DEFAULT '0',
  `agent_profile_id` bigint DEFAULT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'PENDING',
  `verdict` varchar(16) DEFAULT NULL,
  `reason` varchar(1000) DEFAULT NULL,
  `input_text` text,
  `output_text` text,
  `prompt_tokens` int DEFAULT NULL,
  `completion_tokens` int DEFAULT NULL,
  `annotation_id` bigint DEFAULT NULL,
  `sampled_at` datetime(3) NOT NULL,
  `judged_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eval_online_samples_run` (`run_id`),
  KEY `idx_eval_online_samples_ws_status` (`workspace_id`,`status`),
  KEY `idx_eval_online_samples_ws_time` (`workspace_id`,`sampled_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `eval_experiments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `dataset_id` bigint NOT NULL,
  `name` varchar(120) NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'PENDING',
  `variant_a_json` varchar(2000) NOT NULL,
  `variant_b_json` varchar(2000) NOT NULL,
  `run_a_id` bigint DEFAULT NULL,
  `run_b_id` bigint DEFAULT NULL,
  `total_cases` int NOT NULL DEFAULT '0',
  `wins_a` int NOT NULL DEFAULT '0',
  `wins_b` int NOT NULL DEFAULT '0',
  `ties` int NOT NULL DEFAULT '0',
  `win_rate_a` decimal(6,4) DEFAULT NULL,
  `win_rate_b` decimal(6,4) DEFAULT NULL,
  `cost_a` decimal(18,6) DEFAULT NULL,
  `cost_b` decimal(18,6) DEFAULT NULL,
  `cost_diff` decimal(18,6) DEFAULT NULL,
  `error_message` varchar(1000) DEFAULT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `started_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_eval_experiments_ws` (`workspace_id`,`id`),
  KEY `idx_eval_experiments_dataset` (`dataset_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
