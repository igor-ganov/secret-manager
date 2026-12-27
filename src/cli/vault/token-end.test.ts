import { describe, expect, test } from 'bun:test';
import { tokenEnd } from './token-end.ts';

const token = (claims: unknown): string => `h.${Buffer.from(JSON.stringify(claims)).toString('base64url')}.s`;

describe('the end of an access token', () => {
  test('is read in milliseconds', () => {
    expect(tokenEnd(token({ exp: 1700000000 }))).toBe(1700000000000);
  });

  test('a token that does not say is never kept', () => {
    expect([token({}), token({ exp: 'soon' }), 'opaque', ''].map(tokenEnd)).toEqual([0, 0, 0, 0]);
  });
});
