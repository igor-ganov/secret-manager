import { expect, test } from 'bun:test';
import { browserCommand } from './open-browser.ts';

test('the address reaches the browser whole and is never read by a shell', () => {
  const url = 'https://sso.test/authorize?a=1&calc.exe&b=%PATH%';
  for (const platform of ['win32', 'darwin', 'linux']) {
    const [program = '', ...rest] = browserCommand(url, platform);
    expect(['rundll32', 'open', 'xdg-open']).toContain(program);
    expect(rest.at(-1)).toBe(url);
  }
});
