-- 0.0.2-rc.1 性能可观测（ADR-0094）：模型调用首 token 延迟
ALTER TABLE `usage_records` ADD COLUMN `ttft_ms` bigint DEFAULT NULL;
