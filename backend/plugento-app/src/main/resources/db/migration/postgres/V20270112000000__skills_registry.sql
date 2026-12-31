-- 0.0.2-rc.2 Agent Skills（SKILL.md）与 MCP Registry 开放生态（ADR-0102）：技能来源、信任等级、内容指纹与标准 frontmatter 元数据
-- description 放宽到 1024 以承载 Agent Skills 标准（frontmatter description ≤1024）
ALTER TABLE skills ALTER COLUMN description TYPE VARCHAR(1024);

ALTER TABLE skills
  ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'local',
  ADD COLUMN trust_level VARCHAR(16) NOT NULL DEFAULT 'local',
  ADD COLUMN license VARCHAR(128),
  ADD COLUMN compatibility VARCHAR(500),
  ADD COLUMN metadata_json TEXT,
  ADD COLUMN allowed_tools VARCHAR(1024),
  ADD COLUMN content_hash CHAR(64);
