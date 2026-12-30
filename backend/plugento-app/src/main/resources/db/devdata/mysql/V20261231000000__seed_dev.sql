-- 开发 / 测试种子数据（只有 test / dev profile 加载 db/devdata 时才会执行）
-- 管理员账号：admin / plugento-dev（仅开发测试使用，口令哈希为 BCrypt）
-- INSERT IGNORE：归档后种子版本号挪到基线之后（ADR-0063），旧测试库里已存在同 ID 种子时重跑不报错
INSERT IGNORE INTO workspaces (id, name, created_at, updated_at)
VALUES (1, 'Plugento Dev Workspace', '2026-12-18 00:00:00.000', '2026-12-18 00:00:00.000');

INSERT IGNORE INTO users (id, username, password_hash, display_name, status, created_at, updated_at)
VALUES (1, 'admin', '$2a$10$O5t5Q.mWqrGwWJuhegiSh.ZsH3zEMlFPbRLAi/zTE9x/0b9uGW77.',
        '管理员', 'ACTIVE', '2026-12-18 00:00:00.000', '2026-12-18 00:00:00.000');

INSERT IGNORE INTO memberships (id, workspace_id, user_id, role, created_at)
VALUES (1, 1, 1, 'ADMIN', '2026-12-18 00:00:00.000');
