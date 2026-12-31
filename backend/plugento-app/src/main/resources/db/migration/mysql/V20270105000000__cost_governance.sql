-- 0.0.2-rc.1 成本与配额治理（ADR-0093）：用量记录缓存 token/成本、模型单价表、成本预算表
ALTER TABLE `usage_records`
  ADD COLUMN `cached_tokens` int NOT NULL DEFAULT '0',
  ADD COLUMN `cost_amount` decimal(18,6) DEFAULT NULL,
  ADD COLUMN `currency` varchar(8) DEFAULT NULL;

CREATE TABLE `model_prices` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `model_pattern` varchar(128) NOT NULL,
  `input_price_per_m` decimal(12,4) NOT NULL DEFAULT '0',
  `output_price_per_m` decimal(12,4) NOT NULL DEFAULT '0',
  `cached_input_price_per_m` decimal(12,4) NOT NULL DEFAULT '0',
  `currency` varchar(8) NOT NULL DEFAULT 'CNY',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_prices_ws_pattern` (`workspace_id`,`model_pattern`),
  KEY `idx_model_prices_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `cost_budgets` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `scope` varchar(16) NOT NULL,
  `target_id` bigint NOT NULL DEFAULT '0',
  `period` varchar(16) NOT NULL,
  `limit_amount` decimal(14,4) NOT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cost_budgets_ws_scope_target_period` (`workspace_id`,`scope`,`target_id`,`period`),
  KEY `idx_cost_budgets_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
