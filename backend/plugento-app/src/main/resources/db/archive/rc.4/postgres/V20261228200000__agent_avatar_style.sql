-- PostgreSQL 方言迁移（ADR-0063 / ADR-0087）：与 db/migration/mysql/V20261228200000__agent_avatar_style.sql 同名版本一一对应，由 MySQL 迁移逐条翻译而来。

-- Agent 动效头像外观（Bloub 预设：shape / color / material / expression）；NULL = 默认外观（蓝色圆形扁平自然表情）
ALTER TABLE agent_profiles ADD COLUMN avatar_style_json JSON NULL;
