-- 0.0.2-rc.2 Agent Skills（SKILL.md）与 MCP Registry 开放生态（ADR-0102）：技能来源、信任等级、内容指纹与标准 frontmatter 元数据
-- description 放宽到 1024 以承载 Agent Skills 标准（frontmatter description ≤1024）
ALTER TABLE `skills`
  MODIFY COLUMN `description` varchar(1024) DEFAULT NULL,
  ADD COLUMN `source` varchar(16) NOT NULL DEFAULT 'local',
  ADD COLUMN `trust_level` varchar(16) NOT NULL DEFAULT 'local',
  ADD COLUMN `license` varchar(128) DEFAULT NULL,
  ADD COLUMN `compatibility` varchar(500) DEFAULT NULL,
  ADD COLUMN `metadata_json` text DEFAULT NULL,
  ADD COLUMN `allowed_tools` varchar(1024) DEFAULT NULL,
  ADD COLUMN `content_hash` char(64) DEFAULT NULL;
