import { describe, expect, test } from 'bun:test';
import { createVaultKey } from './create-vault-key.ts';
import { openEntry, sealEntry } from './entry-sealing.ts';
import { unwrapVaultKey, wrapVaultKey } from './key-wrapping.ts';
import { createRecoveryKey, formatRecoveryKey, parseRecoveryKey } from './recovery-key.ts';

const place = { vaultId: 'v1', entryId: 'e1', version: 1 } as const;
const body = new TextEncoder().encode('x');
const secret = (): Uint8Array<ArrayBuffer> => crypto.getRandomValues(new Uint8Array(32));

describe('vault key wrapping (V-2.4, V-2.5)', () => {
  test('the unwrapped key opens what the original sealed', async () => {
    const key = await createVaultKey();
    const kek = secret();
    const unwrapped = await unwrapVaultKey({ kind: 'recovery', vaultId: 'v1', secret: kek }, await wrapVaultKey({ kind: 'recovery', vaultId: 'v1', secret: kek }, key));
    expect(unwrapped && (await openEntry(unwrapped, place, await sealEntry(key, place, body)))).toEqual(body);
  });

  test('refuses another secret, purpose or vault', async () => {
    const kek = secret();
    const wrapped = await wrapVaultKey({ kind: 'recovery', vaultId: 'v1', secret: kek }, await createVaultKey());
    expect(await unwrapVaultKey({ kind: 'recovery', vaultId: 'v1', secret: secret() }, wrapped)).toBeUndefined();
    expect(await unwrapVaultKey({ kind: 'passkey', vaultId: 'v1', secret: kek }, wrapped)).toBeUndefined();
    expect(await unwrapVaultKey({ kind: 'recovery', vaultId: 'v2', secret: kek }, wrapped)).toBeUndefined();
  });
});

describe('recovery key', () => {
  test('survives being printed and typed back', () => {
    const key = createRecoveryKey();
    const printed = formatRecoveryKey(key);
    expect(parseRecoveryKey(printed)).toEqual(key);
    expect(parseRecoveryKey(printed.toLowerCase().replaceAll('-', ' '))).toEqual(key);
  });

  test('a typing mistake is noticed, not turned into another key', () => {
    const printed = formatRecoveryKey(createRecoveryKey());
    const wrong = (printed.startsWith('A') ? 'B' : 'A') + printed.slice(1);
    expect(parseRecoveryKey(wrong)).toBeUndefined();
    expect(parseRecoveryKey(printed.slice(0, -1))).toBeUndefined();
    expect(parseRecoveryKey('')).toBeUndefined();
  });
});
