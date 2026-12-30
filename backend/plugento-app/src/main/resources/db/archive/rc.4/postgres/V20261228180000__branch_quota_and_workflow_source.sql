-- PostgreSQL 方言迁移（ADR-0063 / ADR-0087）：与 db/migration/mysql/V20261228180000__branch_quota_and_workflow_source.sql 同名版本一一对应，由 MySQL 迁移逐条翻译而来。

-- rc.4 分支协作补全（ADR-0055）：分支配额、工作流来源主线自动建分支
ALTER TABLE sessions ADD COLUMN branch_token_limit_m NUMERIC(12,6) NULL;

ALTER TABLE workflow_runs ADD COLUMN source_session_id BIGINT NULL;
