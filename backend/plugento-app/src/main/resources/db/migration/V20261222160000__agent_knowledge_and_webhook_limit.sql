-- Agent 级知识库绑定与 Webhook 单触发器限流覆盖
ALTER TABLE agent_profiles
  ADD COLUMN knowledge_base_keys_json JSON NULL AFTER plugin_keys_json;

ALTER TABLE webhook_triggers
  ADD COLUMN rate_limit_per_minute INT NULL AFTER prompt;
