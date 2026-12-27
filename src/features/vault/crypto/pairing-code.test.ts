import { expect, test } from 'bun:test';
import { createPairingCode, formatPairingCode, parsePairingCode } from './pairing-code.ts';

const SITE = 'https://secret.test';

test('a pairing code survives being shown and scanned', () => {
  const code = createPairingCode('vault-00000000000001', 7);
  const shown = formatPairingCode(SITE, code);
  expect(shown.startsWith(`${SITE}/pair#v1.vault-00000000000001.`)).toBe(true);
  expect(parsePairingCode(shown)).toEqual(code);
  expect(parsePairingCode(` ${shown}\n`)).toEqual(code);
});

test('the secret is only behind the #, which no browser sends to a server', () => {
  const { hash, pathname, search } = new URL(formatPairingCode(SITE, createPairingCode('v', 0)));
  expect({ pathname, search }).toEqual({ pathname: '/pair', search: '' });
  expect(hash.length).toBeGreaterThan(43);
});

test('anything else is not a pairing code', () => {
  const shown = formatPairingCode(SITE, createPairingCode('v', 0));
  for (const wrong of ['', 'https://secret.test/pair', shown.replace('#v1.', '#v2.'), shown.replace(/\.0$/, '.x'), shown.replace(/\.0$/, ''), shown.replace(/.\.0$/, '.0')]) {
    expect(parsePairingCode(wrong)).toBeUndefined();
  }
});
