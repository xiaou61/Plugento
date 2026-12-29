ALTER TABLE agent_profiles
  ADD COLUMN token_quota_m DECIMAL(12,3) NULL COMMENT '每月 Token 限额（单位：百万 tokens；NULL=不限）' AFTER knowledge_base_keys_json;
