import { expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { createSeenRevision } from '../client/seen-revision.ts';
import { createVaultClient } from '../client/create-vault-client.ts';
import type { VaultTransport } from '../client/vault-transport.ts';
import { createVaultKey } from '../crypto/create-vault-key.ts';
import { createVaultStore } from './create-vault-store.ts';

const entry = (name: string, value: string) => ({ name, kind: 'password', group: '', description: '', value: new TextEncoder().encode(value) }) as const;

/* The steps as they stand in the document, or the document is wrong. */
const stepsOf = async (vaultId: string, revision: number, time: number): Promise<string> => {
  const text = await Bun.file('documentation/operations/vault-repair.md').text();
  const [, steps = ''] = /```sql repair\n([\s\S]*?)```/.exec(text) ?? [];
  return steps.replaceAll('<vault>', vaultId).replaceAll('<revision>', String(revision)).replaceAll('<time>', String(time));
};

test('a vault overwritten by somebody with the sign-in is put back and can be written again', async () => {
  let time = 1000;
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  const store = createVaultStore({ database: createSqliteD1(db), now: () => (time += 1) });
  const transport: VaultTransport = {
    load: async () => {
      const found = await store.find('owner');
      return found && { ...found, keys: await store.listKeys('v1'), entries: await store.listCurrent('v1') };
    },
    create: (made) => store.create({ ...made, subject: 'owner' }),
    commit: (commit) => store.commit('v1', commit),
    addKey: (key) => store.addKey('v1', key),
    removeKey: (keyId) => store.removeKey('v1', keyId),
  };
  const client = createVaultClient({ transport, vaultKey: await createVaultKey(), vaultId: 'v1', seen: createSeenRevision() });
  await client.create([{ keyId: 'paper', kind: 'recovery', label: 'paper', wrapped: 'dw' }, { keyId: 'phone', kind: 'device', label: 'phone', wrapped: 'dw' }]);
  await client.update(() => [{ kind: 'put', entryId: 'a', entry: entry('a', 'one') }, { kind: 'put', entryId: 'b', entry: entry('b', 'two') }]);
  await client.update(() => [{ kind: 'put', entryId: 'a', entry: entry('a', 'three') }]);
  const good = await client.open();
  expect(good.kind).toBe('ok');

  await store.commit('v1', { base: 2, manifest: 'junk', changes: [{ kind: 'put', entryId: 'a', version: 3, body: 'junk' }, { kind: 'remove', entryId: 'b' }] });
  await store.commit('v1', { base: 3, manifest: 'junk', changes: [{ kind: 'put', entryId: 'a', version: 4, body: 'junk' }, { kind: 'put', entryId: 'c', version: 1, body: 'junk' }] });
  await store.removeKey('v1', 'phone');
  expect((await client.open()).kind).toBe('unreadable');

  const { superseded_at: when } = db.query<{ superseded_at: number }, []>('SELECT superseded_at FROM vault_manifests WHERE revision = 2').get() ?? { superseded_at: 0 };
  db.exec(await stepsOf('v1', 2, when));
  expect(await client.open()).toEqual(good);
  expect((await store.listKeys('v1')).map(({ keyId }) => keyId)).toEqual(['paper', 'phone']);
  expect(await client.update(() => [{ kind: 'put', entryId: 'a', entry: entry('a', 'four') }])).toEqual({ kind: 'ok' });
  expect(await client.update(() => [{ kind: 'put', entryId: 'c', entry: entry('c', 'five') }])).toEqual({ kind: 'ok' });
  const after = await client.open();
  expect(after.kind === 'ok' && after.entries.map(({ entry: { name, value } }) => [name, new TextDecoder().decode(value)])).toEqual([['a', 'four'], ['b', 'two'], ['c', 'five']]);
  /* What is kept now is the good state again, for the next repair. */
  const kept = db.query<{ manifest: string; superseded_at: number }, []>('SELECT manifest, superseded_at FROM vault_manifests WHERE revision IN (2, 3) ORDER BY revision').all();
  expect(kept.map(({ manifest, superseded_at }) => manifest !== 'junk' && superseded_at > when)).toEqual([true, true]);
});
