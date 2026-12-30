-- PostgreSQL 方言迁移（ADR-0063 / ADR-0087）：与 db/migration/mysql/V20261228230000__audit_log_target_index.sql 同名版本一一对应，由 MySQL 迁移逐条翻译而来。

-- 运行追踪按 Run 回查审计日志：补充 (workspace_id, target_type, target_id) 索引，避免旧 Run 全表倒序扫描
CREATE INDEX idx_audit_logs_ws_target ON audit_logs (workspace_id, target_type, target_id);
