-- 运行追踪按 Run 回查审计日志：补充 (workspace_id, target_type, target_id) 索引，避免旧 Run 全表倒序扫描
CREATE INDEX idx_audit_logs_ws_target ON audit_logs (workspace_id, target_type, target_id);
