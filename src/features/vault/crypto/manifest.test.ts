import { describe, expect, test } from 'bun:test';
import { createVaultKey } from './create-vault-key.ts';
import { openManifest, sealManifest } from './manifest.ts';

const manifest = { revision: 7, entries: { e1: 3, e2: 1 } } as const;

describe('manifest and rollback (V-2.2)', () => {
  test('opens at or after the revision last seen', async () => {
    const key = await createVaultKey();
    const sealed = await sealManifest(key, 'v1', manifest);
    expect(await openManifest(key, 'v1', sealed, 7)).toEqual({ kind: 'ok', manifest });
    expect(await openManifest(key, 'v1', sealed, 0)).toEqual({ kind: 'ok', manifest });
  });

  test('refuses an older state than already seen', async () => {
    const key = await createVaultKey();
    expect(await openManifest(key, 'v1', await sealManifest(key, 'v1', manifest), 8)).toEqual({
      kind: 'rolled-back',
      revision: 7,
      lastSeen: 8,
    });
  });

  test('refuses another vault, another key and a body of the wrong shape', async () => {
    const key = await createVaultKey();
    const sealed = await sealManifest(key, 'v1', manifest);
    expect(await openManifest(key, 'v2', sealed, 0)).toEqual({ kind: 'unreadable' });
    expect(await openManifest(await createVaultKey(), 'v1', sealed, 0)).toEqual({ kind: 'unreadable' });
    const odd = await sealManifest(key, 'v1', { revision: -1, entries: {} });
    expect(await openManifest(key, 'v1', odd, 0)).toEqual({ kind: 'unreadable' });
  });
});
