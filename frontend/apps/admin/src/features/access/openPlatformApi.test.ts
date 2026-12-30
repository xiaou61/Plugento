import { describe, expect, it } from 'vitest';
import { parseOrigins } from './openPlatformApi';

describe('parseOrigins', () => {
  it('splits allowedOrigins by newline or comma and trims blanks', () => {
    expect(parseOrigins('https://a.example.com\nhttps://b.example.com, https://c.example.com')).toEqual([
      'https://a.example.com',
      'https://b.example.com',
      'https://c.example.com',
    ]);
    expect(parseOrigins('   \n , ')).toEqual([]);
    expect(parseOrigins(undefined)).toEqual([]);
  });
});
