import type { SkillImportInput } from './types';

/** ArrayBuffer → Base64（zip 包经 JSON 上传；分块避免参数过多）。 */
export function arrayBufferToBase64(buffer: ArrayBuffer): string {
  const bytes = new Uint8Array(buffer);
  let binary = '';
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

/** 单文件 SKILL.md → 导入请求。 */
export async function buildMarkdownImport(file: File): Promise<SkillImportInput> {
  const content = await file.text();
  if (!content.trim()) {
    throw new Error('SKILL.md 内容为空');
  }
  return { fileName: file.name, content };
}

/** zip 包 → 导入请求（解压与校验在后端完成，含路径穿越/大小限制）。 */
export async function buildZipImport(file: File): Promise<SkillImportInput> {
  const zipBase64 = arrayBufferToBase64(await file.arrayBuffer());
  return { zipBase64 };
}

/** 目录导入：只读取 SKILL.md 正文，其余文件仅上传路径（由后端列入 ignoredFiles）。 */
export async function buildDirectoryImport(files: File[]): Promise<SkillImportInput> {
  if (files.length === 0) {
    throw new Error('未选择目录或目录为空');
  }
  const skillFiles = files.filter((file) => file.name === 'SKILL.md');
  if (skillFiles.length === 0) {
    throw new Error('所选目录中缺少 SKILL.md');
  }
  if (skillFiles.length > 1) {
    throw new Error('所选目录中包含多个 SKILL.md，无法确定导入哪一个');
  }
  const skillFile = skillFiles[0];
  const skillContent = await skillFile.text();
  return {
    files: files.map((file) => ({
      path: file.webkitRelativePath || file.name,
      content: file === skillFile ? skillContent : null,
    })),
  };
}
