import { describe, expect, it } from 'vitest';
import { buildGrantPayload } from './api';

describe('buildGrantPayload', () => {
  it('trims subjectId and fills permission/effect defaults', () => {
    expect(buildGrantPayload({ resourceType: 'agent', resourceId: 1, subjectType: 'ORG', subjectId: ' 12 ' })).toEqual({
      subjectType: 'ORG',
      subjectId: '12',
      permission: 'USE',
      effect: 'ALLOW',
    });
  });

  it('keeps explicit permission and DENY effect', () => {
    expect(
      buildGrantPayload({
        resourceType: 'knowledge_base',
        resourceId: 2,
        subjectType: 'USER',
        subjectId: '3',
        permission: ' USE ',
        effect: 'DENY',
      }),
    ).toEqual({ subjectType: 'USER', subjectId: '3', permission: 'USE', effect: 'DENY' });
  });
});
