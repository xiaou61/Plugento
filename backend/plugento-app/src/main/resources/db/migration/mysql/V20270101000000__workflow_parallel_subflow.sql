-- rc.5 工作流 2.0（ADR-0084）：并行步骤与子流程步骤
-- workflow_runs.parent_run_id 记录子流程子运行的父运行归属
ALTER TABLE workflow_runs ADD COLUMN parent_run_id BIGINT NULL AFTER source_session_id,
                          ADD INDEX idx_workflow_runs_parent (workspace_id, parent_run_id);
-- workflow_run_steps 增加并行步骤运行态 JSON（配置+子步骤结果）、子流程工作流 ID 与输入模板快照
ALTER TABLE workflow_run_steps ADD COLUMN sub_steps_json TEXT NULL AFTER max_retries,
                                ADD COLUMN sub_workflow_id BIGINT NULL AFTER sub_steps_json,
                                ADD COLUMN input_template TEXT NULL AFTER sub_workflow_id;
