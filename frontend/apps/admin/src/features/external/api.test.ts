import { describe, expect, it } from 'vitest';
import { splitCommand } from './api';

describe('splitCommand', () => {
  it('keeps quoted arguments with spaces and escapes', () => {
    expect(splitCommand('npx -y claude-code-acp --cwd "/my workspace"')).toEqual([
      'npx',
      '-y',
      'claude-code-acp',
      '--cwd',
      '/my workspace',
    ]);
    expect(splitCommand(`cmd --name 'a b' --escaped a\\ b`)).toEqual(['cmd', '--name', 'a b', '--escaped', 'a b']);
  });
});
