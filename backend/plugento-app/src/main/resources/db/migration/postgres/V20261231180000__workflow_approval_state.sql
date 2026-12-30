-- PostgreSQL 方言迁移（ADR-0063 / ADR-0087）：与 db/migration/mysql/V20261231180000__workflow_approval_state.sql 同名版本一一对应，由 MySQL 迁移逐条翻译而来。

-- rc.5 HITL 审批节点增强（ADR-0074）：审批运行态（会签/或签、待审批人、转交、审批意见、超时）存 workflow_run_steps.approval_json
ALTER TABLE workflow_run_steps ADD COLUMN approval_json TEXT NULL;
