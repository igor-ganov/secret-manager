import { describe, expect, test } from 'bun:test';
import { createVaultKey } from './create-vault-key.ts';
import { openEntry, sealEntry } from './entry-sealing.ts';

const place = { vaultId: 'v1', entryId: 'e1', version: 3 } as const;
const body = new TextEncoder().encode('{"name":"router","description":"home router admin"}');

const flip = (bytes: Uint8Array, index: number): Uint8Array<ArrayBuffer> => {
  const copy = new Uint8Array(bytes);
  copy[index] = (copy[index] ?? 0) ^ 1;
  return copy;
};

describe('entry sealing (V-2.1, V-2.2)', () => {
  test('opens to the same bytes', async () => {
    const key = await createVaultKey();
    expect(await openEntry(key, place, await sealEntry(key, place, body))).toEqual(body);
  });

  test('keeps an empty body and one on the padding edge', async () => {
    const key = await createVaultKey();
    for (const size of [0, 1, 251, 252, 253, 5000]) {
      const plain = crypto.getRandomValues(new Uint8Array(size));
      expect(await openEntry(key, place, await sealEntry(key, place, plain))).toEqual(plain);
    }
  });

  test('sizes of short bodies look the same', async () => {
    const key = await createVaultKey();
    const sizes = await Promise.all([1, 40, 200].map(async (n) => (await sealEntry(key, place, new Uint8Array(n))).length));
    expect(new Set(sizes).size).toBe(1);
  });

  test('the same body never seals to the same bytes', async () => {
    const key = await createVaultKey();
    expect(await sealEntry(key, place, body)).not.toEqual(await sealEntry(key, place, body));
  });

  test.each([
    ['vault', { ...place, vaultId: 'v2' }],
    ['entry', { ...place, entryId: 'e2' }],
    ['version', { ...place, version: 2 }],
  ])('refuses a row moved to another %s', async (_field, other) => {
    const key = await createVaultKey();
    expect(await openEntry(key, other, await sealEntry(key, place, body))).toBeUndefined();
  });

  test('ids cannot be shifted across the separator', async () => {
    const key = await createVaultKey();
    const sealed = await sealEntry(key, { vaultId: 'a|b', entryId: 'c', version: 1 }, body);
    expect(await openEntry(key, { vaultId: 'a', entryId: 'b|c', version: 1 }, sealed)).toBeUndefined();
  });

  test('refuses changed bytes, a short row and another key', async () => {
    const key = await createVaultKey();
    const sealed = await sealEntry(key, place, body);
    expect(await openEntry(key, place, flip(sealed, 0))).toBeUndefined();
    expect(await openEntry(key, place, flip(sealed, sealed.length - 1))).toBeUndefined();
    expect(await openEntry(key, place, sealed.slice(0, 5))).toBeUndefined();
    expect(await openEntry(await createVaultKey(), place, sealed)).toBeUndefined();
  });
});
