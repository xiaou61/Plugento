import { describe, expect, it } from 'vitest';
import { mcpTrustMeta, skillSourceMeta, skillTrustMeta } from './display';
import { arrayBufferToBase64, buildDirectoryImport } from './import';

describe('skill import helpers', () => {
  it('encodes ArrayBuffer to base64 across chunk boundaries', () => {
    const bytes = new Uint8Array(40000);
    for (let i = 0; i < bytes.length; i++) {
      bytes[i] = i % 256;
    }
    const encoded = arrayBufferToBase64(bytes.buffer);
    const decoded = Uint8Array.from(atob(encoded), (char) => char.charCodeAt(0));
    expect(decoded.length).toBe(bytes.length);
    expect(decoded[0]).toBe(0);
    expect(decoded[32768]).toBe(0);
    expect(decoded[39999]).toBe(39999 % 256);
  });

  it('rejects empty directory and directory without SKILL.md', async () => {
    await expect(buildDirectoryImport([])).rejects.toThrow(/未选择目录/);
    const file = new File(['hello'], 'README.md', { type: 'text/markdown' });
    Object.defineProperty(file, 'webkitRelativePath', { value: 'my-skill/README.md' });
    await expect(buildDirectoryImport([file])).rejects.toThrow(/缺少 SKILL\.md/);
  });

  it('maps source and trust labels', () => {
    expect(skillSourceMeta('plugin', true)).toMatchObject({ label: '插件' });
    expect(skillSourceMeta('template')).toMatchObject({ label: '模板' });
    expect(skillSourceMeta('import')).toMatchObject({ label: '导入' });
    expect(skillSourceMeta('local')).toMatchObject({ label: '本地' });
    expect(skillTrustMeta('official')).toMatchObject({ label: '官方信任' });
    expect(skillTrustMeta('community')).toMatchObject({ label: '社区导入 · 未验证' });
    expect(skillTrustMeta('local')).toMatchObject({ label: '本地信任' });
    expect(mcpTrustMeta('official')?.label).toBe('官方信任');
    expect(mcpTrustMeta('community')?.label).toBe('社区 · 未验证');
    expect(mcpTrustMeta(undefined)).toBeNull();
  });
});
