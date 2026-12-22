import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Agent, Session } from '@plugento/core';
import { isExternalAgent } from './agent';
import { formatRelativeTime, formatSize, sortByUpdatedDesc } from './format';

afterEach(() => {
  vi.useRealTimers();
});

describe('web shared helpers', () => {
  it('formatSize 覆盖 B / KB / MB 与空值', () => {
    expect(formatSize()).toBe('');
    expect(formatSize(512)).toBe('512 B');
    expect(formatSize(2048)).toBe('2.0 KB');
    expect(formatSize(2 * 1024 * 1024)).toBe('2.0 MB');
  });

  it('formatRelativeTime 输出相对时间与短日期', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-22T12:00:00Z'));
    expect(formatRelativeTime(null)).toBe('');
    expect(formatRelativeTime('not-a-date')).toBe('');
    expect(formatRelativeTime('2026-12-22T11:59:30Z')).toBe('刚刚');
    expect(formatRelativeTime('2026-12-22T11:55:00Z')).toBe('5分钟前');
    expect(formatRelativeTime('2026-12-22T10:00:00Z')).toBe('2小时前');
    expect(formatRelativeTime('2026-12-20T12:00:00Z')).toBe('2天前');
    expect(formatRelativeTime('2026-12-10T12:00:00Z')).toBe('12-10');
  });

  it('sortByUpdatedDesc 按更新时间倒序且不修改原数组', () => {
    const sessions: Session[] = [
      {
        id: 1,
        title: '旧',
        agentProfileId: null,
        createdAt: '2026-12-20T00:00:00Z',
        updatedAt: '2026-12-20T00:00:00Z',
      },
      {
        id: 2,
        title: '新',
        agentProfileId: null,
        createdAt: '2026-12-20T00:00:00Z',
        updatedAt: '2026-12-22T00:00:00Z',
      },
    ];
    expect(sortByUpdatedDesc(sessions).map((s) => s.id)).toEqual([2, 1]);
    expect(sessions.map((s) => s.id)).toEqual([1, 2]);
  });

  it('isExternalAgent 识别外部运行底座', () => {
    expect(isExternalAgent(null)).toBe(false);
    expect(isExternalAgent({ kind: 'NATIVE', runtimeKind: 'NATIVE' } as Agent)).toBe(false);
    expect(isExternalAgent({ kind: 'NATIVE', runtimeKind: 'DOCKER' } as Agent)).toBe(true);
    expect(isExternalAgent({ kind: 'EXTERNAL', runtimeKind: 'NATIVE' } as Agent)).toBe(true);
  });
});
