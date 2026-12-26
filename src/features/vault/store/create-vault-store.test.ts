import { describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { createVaultStore, HISTORY_MS } from './create-vault-store.ts';

const KEY = { keyId: 'k1', kind: 'recovery', label: 'paper', wrapped: 'w1' } as const;

const build = async () => {
  let time = 1000;
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  const store = createVaultStore({ database: createSqliteD1(db), now: () => time });
  await store.create({ vaultId: 'v1', subject: 'owner', manifest: 'm0', keys: [KEY] });
  return {
    store,
    db,
    at: (next: number) => {
      time = next;
    },
  };
};

const put = (entryId: string, version: number, body: string) => ({ kind: 'put', entryId, version, body }) as const;

describe('vault store (design §4)', () => {
  test('a person has one vault and sees only their own', async () => {
    const { store } = await build();
    expect(await store.find('owner')).toEqual({ vaultId: 'v1', revision: 0, manifest: 'm0' });
    expect(await store.find('stranger')).toBeUndefined();
    expect(await store.create({ vaultId: 'v2', subject: 'owner', manifest: 'x', keys: [KEY] })).toBe(false);
    expect(await store.find('owner')).toEqual({ vaultId: 'v1', revision: 0, manifest: 'm0' });
    expect(await store.listKeys('v2')).toEqual([]);
  });

  test("creating a vault under somebody else's id leaves their vault alone", async () => {
    const { store } = await build();
    expect(await store.create({ vaultId: 'v1', subject: 'stranger', manifest: 'x', keys: [{ ...KEY, keyId: 'theirs' }] })).toBe(false);
    expect((await store.listKeys('v1')).map((key) => key.keyId)).toEqual(['k1']);
    expect(await store.find('stranger')).toBeUndefined();
  });

  test('a change raises the revision and keeps the previous version (V-3.3)', async () => {
    const { store } = await build();
    expect(await store.commit('v1', { base: 0, manifest: 'm1', changes: [put('e1', 1, 'a'), put('e2', 1, 'b')] })).toBe(true);
    expect(await store.commit('v1', { base: 1, manifest: 'm2', changes: [put('e1', 2, 'a2')] })).toBe(true);
    expect(await store.find('owner')).toEqual({ vaultId: 'v1', revision: 2, manifest: 'm2' });
    expect(await store.listCurrent('v1')).toEqual([
      { entryId: 'e1', version: 2, body: 'a2' },
      { entryId: 'e2', version: 1, body: 'b' },
    ]);
    expect(await store.history('v1', 'e1')).toEqual([
      { entryId: 'e1', version: 2, body: 'a2', createdAt: 1000 },
      { entryId: 'e1', version: 1, body: 'a', createdAt: 1000 },
    ]);
  });

  test('a stale change alters nothing at all', async () => {
    const { store } = await build();
    await store.commit('v1', { base: 0, manifest: 'm1', changes: [put('e1', 1, 'a')] });
    expect(await store.commit('v1', { base: 0, manifest: 'late', changes: [put('e1', 2, 'late'), put('e9', 1, 'late')] })).toBe(false);
    expect(await store.find('owner')).toEqual({ vaultId: 'v1', revision: 1, manifest: 'm1' });
    expect(await store.listCurrent('v1')).toEqual([{ entryId: 'e1', version: 1, body: 'a' }]);
    expect(await store.history('v1', 'e1')).toHaveLength(1);
  });

  test('a repeated version is refused as a whole', async () => {
    const { store } = await build();
    await store.commit('v1', { base: 0, manifest: 'm1', changes: [put('e1', 1, 'a')] });
    expect(await store.commit('v1', { base: 1, manifest: 'm2', changes: [put('e2', 1, 'b'), put('e1', 1, 'other')] })).toBe(false);
    expect(await store.find('owner')).toEqual({ vaultId: 'v1', revision: 1, manifest: 'm1' });
    expect(await store.listCurrent('v1')).toEqual([{ entryId: 'e1', version: 1, body: 'a' }]);
  });

  test('a deleted entry leaves the list and stays in history for 90 days', async () => {
    const { store, at } = await build();
    await store.commit('v1', { base: 0, manifest: 'm1', changes: [put('e1', 1, 'a'), put('e2', 1, 'b')] });
    at(2000);
    await store.commit('v1', { base: 1, manifest: 'm2', changes: [{ kind: 'remove', entryId: 'e1' }] });
    expect((await store.listCurrent('v1')).map((entry) => entry.entryId)).toEqual(['e2']);
    at(2000 + HISTORY_MS);
    await store.sweep();
    expect(await store.history('v1', 'e1')).toHaveLength(1);
    at(2001 + HISTORY_MS);
    await store.sweep();
    expect(await store.history('v1', 'e1')).toEqual([]);
    expect(await store.listCurrent('v1')).toHaveLength(1);
  });

  test('keys are added and removed, but never the last one', async () => {
    const { store } = await build();
    await store.addKey('v1', { keyId: 'k2', kind: 'device', label: 'console', wrapped: 'w2' });
    expect(await store.listKeys('v1')).toHaveLength(2);
    expect(await store.removeKey('v1', 'k1')).toBe(true);
    expect(await store.removeKey('v1', 'k2')).toBe(false);
    expect((await store.listKeys('v1')).map((key) => key.keyId)).toEqual(['k2']);
  });
});
