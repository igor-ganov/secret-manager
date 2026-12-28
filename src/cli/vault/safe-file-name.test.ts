import { expect, test } from 'bun:test';
import { safeFileName } from './safe-file-name.ts';

test('the name of an entry cannot leave its folder or name a device', () => {
  const names = ['mail', 'Библиотека 2', '../../.ssh/authorized_keys', '..', '.', '', '/etc/passwd', 'a\\b:c', 'con', 'NUL.txt', 'x\u0000y\n', 'end. ', '-rf'];
  expect(names.map(safeFileName)).toEqual([
    'mail', 'Библиотека 2', '__.._.ssh_authorized_keys', '_', '_', '_', '_etc_passwd', 'a_b_c', '_con', '_NUL.txt', 'x_y_', 'end_', '-rf',
  ]);
  expect(safeFileName('a'.repeat(1000))).toHaveLength(100);
});
