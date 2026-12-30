import { expect, test } from 'bun:test';
import { parseVaultArgs } from './parse-vault-args.ts';

test('a value stands after its option or after an equals sign', () => {
  const options = { why: 'to look', computer: 'c1' };
  expect(parseVaultArgs(['--why', 'to look', '--computer', 'c1'])?.options).toEqual(options);
  expect(parseVaultArgs(['--why=to look', '--computer=c1'])?.options).toEqual(options);
});

test('after an equals sign the value is taken as it is', () => {
  expect(parseVaultArgs(['--why=--a=b'])?.options).toEqual({ why: '--a=b' });
  expect(parseVaultArgs(['a=b'])?.names).toEqual(['a=b']);
});

test('an unknown option, or a value for one that takes none, is not understood', () => {
  expect(parseVaultArgs(['--other=x'])).toBeUndefined();
  expect(parseVaultArgs(['--no-wait=x'])).toBeUndefined();
  expect(parseVaultArgs(['--why'])).toBeUndefined();
});
