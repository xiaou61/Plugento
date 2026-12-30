-- PostgreSQL 方言迁移（ADR-0063 / ADR-0087）：与 db/migration/mysql/V20261231200000__workflow_step_retry_timeout.sql 同名版本一一对应，由 MySQL 迁移逐条翻译而来。

-- rc.5 工作流 2.0 第一步（ADR-0075）：Agent 步骤级超时与失败重试配置
ALTER TABLE workflow_run_steps ADD COLUMN timeout_seconds INT NULL,
  ADD COLUMN max_retries INT NULL;
