-- rc.4 分支协作补全（ADR-0055）：分支配额、工作流来源主线自动建分支

ALTER TABLE sessions ADD COLUMN branch_token_limit_m DECIMAL(12,6) NULL AFTER merged_at;

ALTER TABLE workflow_runs ADD COLUMN source_session_id BIGINT NULL AFTER triggered_by;
