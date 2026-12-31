-- 0.0.2-rc.1 Agent 版本化与发布门禁（ADR-0096）：版本快照表 + 发布/灰度字段
ALTER TABLE `agent_profiles`
  ADD COLUMN `published_version_no` int DEFAULT NULL,
  ADD COLUMN `canary_version_no` int DEFAULT NULL,
  ADD COLUMN `canary_percent` int NOT NULL DEFAULT '0';

CREATE TABLE `agent_profile_versions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` bigint NOT NULL,
  `agent_profile_id` bigint NOT NULL,
  `version_no` int NOT NULL,
  `snapshot_json` longtext NOT NULL,
  `change_note` varchar(500) DEFAULT NULL,
  `created_by` bigint NOT NULL DEFAULT '0',
  `created_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_profile_versions_agent_version` (`agent_profile_id`,`version_no`),
  KEY `idx_agent_profile_versions_ws_agent` (`workspace_id`,`agent_profile_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
