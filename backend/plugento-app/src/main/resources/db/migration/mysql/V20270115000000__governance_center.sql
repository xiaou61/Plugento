-- 0.0.2-rc.2 Agent 治理中心（ADR-0105）：每 Agent 治理元数据表 + 变更评审单
CREATE TABLE `agent_governance_profiles` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `agent_profile_id` bigint NOT NULL,
  `owner_user_id` bigint DEFAULT NULL,
  `risk_level` varchar(16) NOT NULL DEFAULT 'MEDIUM',
  `autonomy_level` varchar(24) NOT NULL DEFAULT 'WRITE_CONFIRM',
  `review_cycle_days` int NOT NULL DEFAULT '90',
  `last_reviewed_at` datetime(3) DEFAULT NULL,
  `last_reviewed_by` bigint DEFAULT NULL,
  `review_note` varchar(500) DEFAULT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_governance_agent` (`agent_profile_id`),
  KEY `idx_agent_governance_ws` (`workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `agent_governance_change_requests` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `agent_profile_id` bigint NOT NULL,
  `workflow_id` bigint NOT NULL,
  `workflow_run_id` bigint NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'PENDING',
  `proposed_json` text NOT NULL,
  `note` varchar(500) DEFAULT NULL,
  `created_by` bigint NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  `resolved_at` datetime(3) DEFAULT NULL,
  `resolved_by` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_agent_gov_changes_ws_agent` (`workspace_id`,`agent_profile_id`),
  KEY `idx_agent_gov_changes_ws_status` (`workspace_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
