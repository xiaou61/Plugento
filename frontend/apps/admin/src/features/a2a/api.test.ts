import { describe, expect, it } from 'vitest';
import { buildRemoteAgentPayload } from './api';

describe('buildRemoteAgentPayload', () => {
  it('trims fields and omits empty credential / header name', () => {
    const payload = buildRemoteAgentPayload({
      name: ' Peer ',
      agentCardUrl: ' https://peer.test/.well-known/agent-card.json ',
      trustLevel: 'verified',
      authType: 'BEARER',
      authToken: '  ',
      authHeaderName: 'X-Ignored',
      enabled: true,
    });
    expect(payload).toMatchObject({
      name: 'Peer',
      agentCardUrl: 'https://peer.test/.well-known/agent-card.json',
      trustLevel: 'verified',
      authType: 'BEARER',
      enabled: true,
    });
    expect(payload).not.toHaveProperty('authToken');
    expect(payload).not.toHaveProperty('authHeaderName');
  });

  it('includes header name for HEADER auth and trimmed token when provided', () => {
    const payload = buildRemoteAgentPayload({
      name: '',
      agentCardUrl: 'https://peer.test/card.json',
      trustLevel: 'community',
      authType: 'HEADER',
      authToken: ' secret-token ',
      authHeaderName: ' X-Api-Key ',
      enabled: false,
    });
    expect(payload).toMatchObject({
      authType: 'HEADER',
      authHeaderName: 'X-Api-Key',
      authToken: 'secret-token',
      enabled: false,
    });
    expect(payload).not.toHaveProperty('name');
  });
});
