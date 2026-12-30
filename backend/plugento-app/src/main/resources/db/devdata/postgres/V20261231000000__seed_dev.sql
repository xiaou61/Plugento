-- PostgreSQL 开发 / 测试种子数据（只有 test / dev profile 加载 db/devdata/postgres 时才会执行；ADR-0063 / ADR-0087）
-- 管理员账号：admin / plugento-dev（仅开发测试使用，口令哈希为 BCrypt）
-- ON CONFLICT DO NOTHING：旧测试库重跑种子不报错（对应 MySQL 侧 INSERT IGNORE）
INSERT INTO workspaces (id, name, created_at, updated_at)
VALUES (1, 'Plugento Dev Workspace', '2026-12-18 00:00:00.000', '2026-12-18 00:00:00.000')
ON CONFLICT DO NOTHING;

INSERT INTO users (id, username, password_hash, display_name, status, created_at, updated_at)
VALUES (1, 'admin', '$2a$10$O5t5Q.mWqrGwWJuhegiSh.ZsH3zEMlFPbRLAi/zTE9x/0b9uGW77.',
        '管理员', 'ACTIVE', '2026-12-18 00:00:00.000', '2026-12-18 00:00:00.000')
ON CONFLICT DO NOTHING;

INSERT INTO memberships (id, workspace_id, user_id, role, created_at)
VALUES (1, 1, 1, 'ADMIN', '2026-12-18 00:00:00.000')
ON CONFLICT DO NOTHING;

-- 显式写入 id 不会推进 IDENTITY 序列，需手动对齐到当前最大值
SELECT setval(pg_get_serial_sequence('workspaces', 'id'), (SELECT MAX(id) FROM workspaces));
SELECT setval(pg_get_serial_sequence('users', 'id'), (SELECT MAX(id) FROM users));
SELECT setval(pg_get_serial_sequence('memberships', 'id'), (SELECT MAX(id) FROM memberships));
