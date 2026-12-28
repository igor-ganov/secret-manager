import { expect, test } from 'bun:test';
import { tableRow } from './table-row.ts';

test('what steers the terminal or cannot be seen is not printed', () => {
  expect(tableRow(['a\tb\u001b[31m', 'x\u202ey\u200bz\ufeff', 'one\u2028two', 'Büro 東京'])).toBe('a b [31m\tx y z \tone two\tBüro 東京');
});
