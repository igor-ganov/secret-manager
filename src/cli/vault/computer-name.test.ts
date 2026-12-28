import { expect, test } from 'bun:test';
import { computerNameOf } from './computer-name.ts';

test('the model, or the host name where the system does not tell it', async () => {
  const named = (read: () => Promise<string>) => computerNameOf({ read, hostname: 'host' });
  expect(await named(async () => 'ThinkPad X1\n')).toBe('ThinkPad X1');
  for (const empty of ['', '\n', 'To Be Filled By O.E.M.', 'System Product Name', 'Default string']) {
    expect(await named(async () => empty)).toBe('host');
  }
  expect(await named(() => Promise.reject(new Error('no such file')))).toBe('host');
});
