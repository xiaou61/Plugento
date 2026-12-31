import { describe, expect, it } from 'vitest';
import { parseServerCardJson, safeHttpUrl, slugRef, toGatewayPrefill } from './prefill';
import type { RegistryServer } from './types';

const server: RegistryServer = {
  registryId: 'io.github.someone/pdf-reader',
  name: 'PDF Reader',
  description: 'Extract text',
  version: '0.3.0',
  source: 'official-registry',
  trustLevel: 'community',
  verified: false,
  transport: 'stdio',
  url: '',
  command: ['npx', '-y', '@someone/pdf-mcp'],
  requiredConfig: ['PDF_API_KEY'],
  secretConfig: ['PDF_API_KEY'],
  repositoryUrl: 'https://github.com/someone/pdf-reader',
  homepageUrl: '',
  prefillRef: 'pdf-reader',
  updatedAt: '',
};

describe('mcp registry prefill', () => {
  it('maps registry entry to gateway prefill without credentials', () => {
    const prefill = toGatewayPrefill(server);
    expect(prefill).toEqual({
      ref: 'pdf-reader',
      name: 'PDF Reader',
      transport: 'stdio',
      url: undefined,
      command: ['npx', '-y', '@someone/pdf-mcp'],
      trustLevel: 'community',
      source: 'registry',
      sourceName: 'io.github.someone/pdf-reader',
      sourceVersion: '0.3.0',
    });
    const http = toGatewayPrefill({
      ...server,
      transport: 'http',
      url: 'https://mcp.example.com/pdf',
      trustLevel: 'official',
      prefillRef: '',
      registryId: 'com.modelcontextprotocol/PDF Server',
    });
    expect(http.transport).toBe('http');
    expect(http.url).toBe('https://mcp.example.com/pdf');
    expect(http.command).toBeUndefined();
    expect(http.trustLevel).toBe('official');
    expect(http.ref).toBe('pdf-server');
  });

  it('slugs refs safely', () => {
    expect(slugRef('My Server!')).toBe('my-server');
    expect(slugRef('a/b/__c')).toBe('c');
    expect(slugRef('---')).toBe('mcp-server');
    expect(slugRef('x'.repeat(80))).toHaveLength(64);
  });

  it('parses server card with transport.url', () => {
    const prefill = parseServerCardJson(
      JSON.stringify({
        serverInfo: { name: 'knowledge-tool', title: 'Knowledge Tool', version: '1.0.0' },
        transport: { type: 'streamable-http', url: 'https://tools.example.com/mcp' },
      }),
    );
    expect(prefill).toMatchObject({
      ref: 'knowledge-tool',
      name: 'Knowledge Tool',
      transport: 'http',
      url: 'https://tools.example.com/mcp',
      trustLevel: 'local',
      source: 'server-card',
      sourceName: 'knowledge-tool',
      sourceVersion: '1.0.0',
    });
  });

  it('parses registry-shaped card with remotes and packages', () => {
    const remote = parseServerCardJson(
      JSON.stringify({
        server: {
          name: 'io.github.x/remote-one',
          version: '2.0.0',
          remotes: [{ type: 'sse', url: 'https://remote.example.com/sse' }],
        },
      }),
    );
    expect(remote.transport).toBe('http');
    expect(remote.url).toBe('https://remote.example.com/sse');
    expect(remote.ref).toBe('remote-one');

    const pkg = parseServerCardJson(
      JSON.stringify({
        name: 'pdf-reader',
        version: '0.1.0',
        packages: [{ registryType: 'npm', identifier: '@acme/pdf-mcp' }],
      }),
    );
    expect(pkg.transport).toBe('stdio');
    expect(pkg.command).toEqual(['npx', '-y', '@acme/pdf-mcp']);
  });

  it('only allows http(s) links from untrusted registry content', () => {
    expect(safeHttpUrl(' https://github.com/a/b ')).toBe('https://github.com/a/b');
    expect(safeHttpUrl('http://example.com')).toBe('http://example.com');
    expect(safeHttpUrl('javascript:alert(1)')).toBe('');
    expect(safeHttpUrl('data:text/html,x')).toBe('');
    expect(safeHttpUrl('')).toBe('');
  });

  it('rejects invalid input', () => {
    expect(() => parseServerCardJson('not json')).toThrow(/JSON/);
    expect(() => parseServerCardJson('[]')).toThrow(/JSON 对象/);
    expect(() => parseServerCardJson('{}')).toThrow(/缺少名称/);
    expect(() => parseServerCardJson(JSON.stringify({ name: 'x' }))).toThrow(/无法从 Server Card 解析/);
  });
});
