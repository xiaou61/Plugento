export type DiffLine = { type: 'same' | 'add' | 'del'; text: string };

/**
 * 行级提示词版本对比：最长公共子序列（LCS）差分。
 * 提示词通常只有几十行，O(n·m) 足够；超过阈值时退化为整段替换，避免卡住页面。
 */
export function lineDiff(before: string, after: string): DiffLine[] {
  const a = before.replace(/\r\n/g, '\n').split('\n');
  const b = after.replace(/\r\n/g, '\n').split('\n');
  if (a.length * b.length > 1_000_000) {
    return [
      ...a.map((text): DiffLine => ({ type: 'del', text })),
      ...b.map((text): DiffLine => ({ type: 'add', text })),
    ];
  }
  const dp: number[][] = Array.from({ length: a.length + 1 }, () => new Array<number>(b.length + 1).fill(0));
  for (let i = a.length - 1; i >= 0; i -= 1) {
    for (let j = b.length - 1; j >= 0; j -= 1) {
      dp[i][j] = a[i] === b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]);
    }
  }
  const out: DiffLine[] = [];
  let i = 0;
  let j = 0;
  while (i < a.length && j < b.length) {
    if (a[i] === b[j]) {
      out.push({ type: 'same', text: a[i] });
      i += 1;
      j += 1;
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      out.push({ type: 'del', text: a[i] });
      i += 1;
    } else {
      out.push({ type: 'add', text: b[j] });
      j += 1;
    }
  }
  while (i < a.length) {
    out.push({ type: 'del', text: a[i] });
    i += 1;
  }
  while (j < b.length) {
    out.push({ type: 'add', text: b[j] });
    j += 1;
  }
  return out;
}

/** 从草稿内容中扫描 {{变量}}（排除内置变量与 {{> key}} 片段引用），用于「从内容识别变量」。 */
export function scanVariables(
  content: string,
  options: { existing?: string[]; reserved?: readonly string[] } = {},
): string[] {
  const existing = new Set(options.existing ?? []);
  const reserved = new Set(options.reserved ?? []);
  const out: string[] = [];
  const pattern = /\{\{\s*(?:>\s*[a-z0-9][a-z0-9-]*\s*\}\}\s*)?([A-Za-z_][A-Za-z0-9_]*)\s*\}\}/g;
  let match: RegExpExecArray | null;
  while ((match = pattern.exec(content)) !== null) {
    const name = match[1];
    if (existing.has(name) || reserved.has(name) || out.includes(name)) continue;
    out.push(name);
  }
  return out;
}
