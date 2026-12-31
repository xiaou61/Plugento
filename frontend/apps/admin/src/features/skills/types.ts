import type { SkillAdminView } from '../../shared/types';

export type SkillForm = { key: string; name: string; description?: string; promptMd: string; enabled?: boolean };

export type SkillImportFile = { path: string; content?: string | null };

/** SKILL.md 导入请求（与后端 SkillImportInput 对齐，三选一：content / files / zipBase64）。 */
export type SkillImportInput = {
  fileName?: string;
  content?: string;
  files?: SkillImportFile[];
  zipBase64?: string;
};

export type SkillImportResult = {
  skill: SkillAdminView;
  ignoredFiles: string[];
  warnings: string[];
};

export type SkillImportMode = 'file' | 'dir' | 'zip';
