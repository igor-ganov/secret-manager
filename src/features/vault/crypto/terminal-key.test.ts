import { expect, test } from 'bun:test';
import { openAsk, sealAsk } from './approval-sealing.ts';
import { createVaultKey } from './create-vault-key.ts';
import { deriveLinkKey, exportLinkKey } from './link-key.ts';
import { deriveTerminalKey } from './terminal-key.ts';

const PLACE = { vaultId: 'v', clientId: 'c', requestId: 'r' } as const;
const body = new TextEncoder().encode('{}');

const linkKeyOf = async () => {
  const raw = new Uint8Array(await crypto.subtle.exportKey('raw', await createVaultKey()));
  return deriveLinkKey(raw, { vaultId: 'v', clientId: 'c', label: 'laptop' });
};

test('the key for the terminal is the same for both sides, and is not the link key (AP-9.2)', async () => {
  const linkKey = await linkKeyOf();
  const [one, two] = [await deriveTerminalKey(linkKey), await deriveTerminalKey(linkKey)];
  expect(await exportLinkKey(one)).toEqual(await exportLinkKey(two));
  expect(await exportLinkKey(one)).not.toEqual(await exportLinkKey(linkKey));
});

test('neither key opens what the other one sealed (AP-9.2)', async () => {
  const linkKey = await linkKeyOf();
  const terminalKey = await deriveTerminalKey(linkKey);
  expect(await openAsk(terminalKey, PLACE, await sealAsk(linkKey, PLACE, body))).toBeUndefined();
  expect(await openAsk(linkKey, PLACE, await sealAsk(terminalKey, PLACE, body))).toBeUndefined();
  expect(await openAsk(terminalKey, PLACE, await sealAsk(terminalKey, PLACE, body))).toEqual(body);
});
