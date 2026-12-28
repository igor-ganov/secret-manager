import { expect, test } from 'bun:test';
import { fingerprintOf } from './fingerprint.ts';

test('a fingerprint shows 80 bits', async () => {
  expect(await fingerprintOf(new TextEncoder().encode('abc'))).toBe('BA78 16BF 8F01 CFEA 4141');
});
