-- rc.5 多渠道群聊、邮件推送、消息卡片与审批推送/超时升级（ADR-0086）

-- 群聊会话归属：同一渠道 + 同一群会话映射到确定性工作区会话，并记录执行身份（owner）
CREATE TABLE im_group_sessions (
  id BIGINT NOT NULL AUTO_INCREMENT,
  workspace_id BIGINT NOT NULL,
  channel_type VARCHAR(16) NOT NULL,
  channel_key VARCHAR(64) NOT NULL,
  conversation_id VARCHAR(191) NOT NULL,
  session_id BIGINT NULL,
  owner_user_id BIGINT NOT NULL,
  last_run_id BIGINT NULL,
  last_trigger_external_user_id VARCHAR(255) NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_im_group_sessions_conv (channel_type, channel_key, conversation_id),
  KEY idx_im_group_sessions_ws (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 群聊确认单按群会话归属（单聊为 NULL，走原有 external_user_id 查询）
ALTER TABLE im_confirmations
  ADD COLUMN conversation_id VARCHAR(191) NULL AFTER external_user_id,
  ADD KEY idx_im_confirmations_conv (channel_id, conversation_id, status);

ALTER TABLE channel_confirmations
  ADD COLUMN conversation_id VARCHAR(191) NULL AFTER external_user_id,
  ADD KEY idx_channel_confirmations_conv (channel_id, conversation_id, status);

-- 企业微信渠道群聊配置（botName / groupTriggerPrefix / groupOwnerUserId）
ALTER TABLE wecom_channels ADD COLUMN config_json TEXT NULL AFTER default_agent_profile_id;

-- 推送投递记录按来源过滤（sourceType + sourceId）
ALTER TABLE push_deliveries
  ADD KEY idx_push_deliveries_source (workspace_id, source_type, source_id, id);
