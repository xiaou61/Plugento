-- rc.4 会话分支协作（ADR-0054）：主线 + 分支 + 采纳到主线
-- 约定：主线会话 parent_session_id/base_event_id/branch_status/merged_at 均为 NULL；分支 status 为 ACTIVE / MERGED。

ALTER TABLE sessions
  ADD COLUMN parent_session_id BIGINT NULL AFTER chat_heard_event_id,
  ADD COLUMN base_event_id BIGINT NULL AFTER parent_session_id,
  ADD COLUMN branch_status VARCHAR(16) NULL AFTER base_event_id,
  ADD COLUMN merged_at DATETIME(3) NULL AFTER branch_status,
  ADD KEY idx_sessions_parent (parent_session_id);
