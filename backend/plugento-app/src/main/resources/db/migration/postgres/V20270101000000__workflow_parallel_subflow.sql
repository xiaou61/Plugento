-- PostgreSQL 方言迁移（ADR-0063 / ADR-0087）：与 db/migration/mysql/V20270101000000__workflow_parallel_subflow.sql 同名版本一一对应。

-- rc.5 工作流 2.0（ADR-0084）：并行步骤与子流程步骤
ALTER TABLE workflow_runs ADD COLUMN parent_run_id BIGINT NULL;
CREATE INDEX idx_workflow_runs_parent ON workflow_runs (workspace_id, parent_run_id);

ALTER TABLE workflow_run_steps ADD COLUMN sub_steps_json TEXT NULL,
  ADD COLUMN sub_workflow_id BIGINT NULL,
  ADD COLUMN input_template TEXT NULL;
