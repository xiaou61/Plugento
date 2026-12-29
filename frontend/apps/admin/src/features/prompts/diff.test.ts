import { describe, expect, it } from 'vitest';
import { lineDiff, scanVariables } from './diff';

describe('prompt diff', () => {
  it('marks unchanged, added and removed lines', () => {
    const diff = lineDiff('第一行\n第二行\n第三行', '第一行\n第三行\n第四行');
    expect(diff.filter((line) => line.type === 'same').map((line) => line.text)).toEqual(['第一行', '第三行']);
    expect(diff.some((line) => line.type === 'del' && line.text === '第二行')).toBe(true);
    expect(diff.some((line) => line.type === 'add' && line.text === '第四行')).toBe(true);
  });

  it('returns all-same for identical content', () => {
    const diff = lineDiff('A\nB', 'A\nB');
    expect(diff).toEqual([
      { type: 'same', text: 'A' },
      { type: 'same', text: 'B' },
    ]);
  });

  it('scans variables while skipping built-ins, includes and existing names', () => {
    const names = scanVariables('你好 {{name}}，{{date}}，{{> shared-rules}}，重复 {{name}} 与新 {{topic}}', {
      existing: ['topic'],
      reserved: ['date'],
    });
    expect(names).toEqual(['name']);
  });
});
