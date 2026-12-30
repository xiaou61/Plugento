-- PostgreSQL 方言迁移（ADR-0063 / ADR-0087）：与 db/migration/mysql/V20261228170000__session_branches.sql 同名版本一一对应，由 MySQL 迁移逐条翻译而来。

-- rc.4 会话分支协作（ADR-0054）：主线 + 分支 + 采纳到主线
-- 约定：主线会话 parent_session_id/base_event_id/branch_status/merged_at 均为 NULL；分支 status 为 ACTIVE / MERGED。
ALTER TABLE sessions ADD COLUMN parent_session_id BIGINT NULL,
  ADD COLUMN base_event_id BIGINT NULL,
  ADD COLUMN branch_status VARCHAR(16) NULL,
  ADD COLUMN merged_at TIMESTAMP(3) NULL;
CREATE INDEX idx_sessions_parent ON sessions (parent_session_id);
