-- 0.0.2-rc.1 安全护栏与 DLP（ADR-0092）：工作区级关键词/正则策略（拦截或脱敏，作用于输入/输出/工具输出）
CREATE TABLE `guardrail_policies` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `name` varchar(100) NOT NULL,
  `kind` varchar(16) NOT NULL,
  `pattern` varchar(500) NOT NULL,
  `action` varchar(16) NOT NULL,
  `scope` varchar(16) NOT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_guardrail_policies_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
