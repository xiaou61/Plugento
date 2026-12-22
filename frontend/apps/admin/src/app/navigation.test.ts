import { describe, expect, it } from 'vitest';
import { ADMIN_ROUTES } from './navigation';
import { ADMIN_TABS } from './route-types';

describe('admin navigation registry', () => {
  it('covers every admin tab once with a lazy component and title', () => {
    expect(ADMIN_ROUTES.map((route) => route.key)).toEqual([...ADMIN_TABS]);
    for (const route of ADMIN_ROUTES) {
      expect(route.component).toBeDefined();
      expect(route.title).toBeTruthy();
      expect(route.subtitle).toBeTruthy();
    }
  });
});
