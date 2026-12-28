import { describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { createVaultStore, HISTORY_MS, PAIRING_MS, REQUEST_MS } from './create-vault-store.ts';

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

  test('an earlier manifest stays for 90 days, so that a hostile write cannot destroy the index', async () => {
    const { store, db, at } = await build();
    const kept = () => db.query('SELECT revision, manifest FROM vault_manifests ORDER BY revision').values();
    at(2000);
    expect(await store.commit('v1', { base: 0, manifest: 'm1', changes: [put('e1', 1, 'a')] })).toBe(true);
    at(3000);
    expect(await store.commit('v1', { base: 1, manifest: 'junk', changes: [] })).toBe(true);
    expect(await store.commit('v1', { base: 1, manifest: 'late', changes: [] })).toBe(false);
    expect(await store.commit('v1', { base: 2, manifest: 'x', changes: [put('e1', 1, 'again')] })).toBe(false);
    expect(kept()).toEqual([[0, 'm0'], [1, 'm1']]);
    at(2001 + HISTORY_MS);
    await store.sweep();
    expect(kept()).toEqual([[1, 'm1']]);
    at(3001 + HISTORY_MS);
    await store.sweep();
    expect(kept()).toEqual([]);
    expect(await store.find('owner')).toEqual({ vaultId: 'v1', revision: 2, manifest: 'junk' });
  });

  test('keys are added and removed, but never the last one', async () => {
    const { store } = await build();
    await store.create({ vaultId: 'v2', subject: 'other', manifest: 'm0', keys: [{ ...KEY, kind: 'device' }] });
    await store.addKey('v2', { keyId: 'k2', kind: 'device', label: 'console', wrapped: 'w2' });
    await store.addKey('v2', { keyId: 'code', kind: 'pairing', label: 'pairing code', wrapped: 'w3' });
    expect(await store.removeKey('v2', 'k1')).toBe(true);
    expect(await store.removeKey('v2', 'k2')).toBe(false);
    expect((await store.listKeys('v2')).map((key) => key.keyId)).toEqual(['code', 'k2']);
  });

  test('the paper key cannot be removed, whatever else is there (V-2.4)', async () => {
    const { store } = await build();
    await store.addKey('v1', { keyId: 'k2', kind: 'device', label: 'console', wrapped: 'w2' });
    expect(await store.removeKey('v1', 'k1')).toBe(false);
    expect(await store.listKeys('v1')).toHaveLength(2);
  });

  test('a removed key stays recoverable for 90 days and its id is not reused', async () => {
    const { store, db, at } = await build();
    const device = { keyId: 'k2', kind: 'device', label: 'console', wrapped: 'w2' } as const;
    await store.addKey('v1', device);
    expect(await store.removeKey('v1', 'k2')).toBe(true);
    expect(await store.removeKey('v1', 'k2')).toBe(false);
    expect(await store.addKey('v1', device)).toBe(false);
    const kept = () => db.query("SELECT wrapped FROM vault_key_copies WHERE key_id = 'k2'").all().length;
    at(1000 + HISTORY_MS);
    await store.sweep();
    expect(kept()).toBe(1);
    at(1001 + HISTORY_MS);
    await store.sweep();
    expect(kept()).toBe(0);
    expect(await store.listKeys('v1')).toHaveLength(1);
  });

  test('a pairing code ends by itself after 5 minutes (V-2.5)', async () => {
    const { store, db, at } = await build();
    await store.addKey('v1', { keyId: 'code', kind: 'pairing', label: 'pairing code', wrapped: 'w3' });
    at(1000 + PAIRING_MS - 1);
    expect(await store.listKeys('v1')).toHaveLength(2);
    at(1000 + PAIRING_MS);
    expect((await store.listKeys('v1')).map((key) => key.keyId)).toEqual(['k1']);
    await store.sweep();
    expect(db.query("SELECT 1 FROM vault_key_copies WHERE key_id = 'code'").all()).toEqual([]);
  });

  test('a request to connect waits for an hour, never counts as a key, and gives its id to the answer', async () => {
    const { store, at } = await build();
    const request = { keyId: 'phone', kind: 'request', label: 'phone', wrapped: 'cHVi' } as const;
    await store.addKey('v1', request);
    at(1000 + REQUEST_MS - 1);
    expect(await store.listKeys('v1')).toHaveLength(2);
    expect(await store.removeKey('v1', 'phone')).toBe(true);
    expect(await store.addKey('v1', { ...request, kind: 'device' })).toBe(true);
    await store.addKey('v1', { ...request, keyId: 'late' });
    at(1000 + REQUEST_MS * 2);
    expect((await store.listKeys('v1')).map(({ keyId }) => keyId)).toEqual(['k1', 'phone']);
    await store.sweep();
    expect(await store.addKey('v1', { ...request, keyId: 'late' })).toBe(true);
  });

  test('a used pairing code is deleted at once', async () => {
    const { store, db } = await build();
    await store.addKey('v1', { keyId: 'code', kind: 'pairing', label: 'pairing code', wrapped: 'w3' });
    expect(await store.removeKey('v1', 'code')).toBe(true);
    expect(db.query("SELECT 1 FROM vault_key_copies WHERE key_id = 'code'").all()).toEqual([]);
  });
});
