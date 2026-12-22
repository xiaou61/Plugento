import type { Agent } from '@plugento/core';

export function isExternalAgent(agent?: Agent | null): boolean {
  return Boolean(agent && (agent.kind === 'EXTERNAL' || (agent.runtimeKind && agent.runtimeKind !== 'NATIVE')));
}
