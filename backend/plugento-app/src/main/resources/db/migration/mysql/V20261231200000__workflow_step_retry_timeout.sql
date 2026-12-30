-- rc.5 工作流 2.0 第一步（ADR-0075）：Agent 步骤级超时与失败重试配置
ALTER TABLE workflow_run_steps ADD COLUMN timeout_seconds INT NULL AFTER approval_json,
                            ADD COLUMN max_retries INT NULL AFTER timeout_seconds;
