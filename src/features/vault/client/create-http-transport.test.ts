import { describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { createVaultApi } from '../api/create-vault-api.ts';
import { createVaultKey } from '../crypto/create-vault-key.ts';
import { createVaultStore } from '../store/create-vault-store.ts';
import { createHttpTransport, VaultHttpError } from './create-http-transport.ts';
import { createSeenRevision } from './seen-revision.ts';
import { createVaultClient } from './create-vault-client.ts';

const KEY = { keyId: 'k1', kind: 'recovery', label: 'paper', wrapped: 'dzE' } as const;

const build = async (token = 'good') => {
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  const api = createVaultApi({
    store: createVaultStore({ database: createSqliteD1(db), now: Date.now }),
    access: async (request) =>
      request.headers.get('authorization') === 'Bearer good' ? { kind: 'granted', subject: 'owner' } : { kind: 'unauthenticated' },
  });
  return createHttpTransport({
    url: 'https://secret.test/api/vault',
    accessToken: async () => token,
    fetch: (url, init) => api(new Request(url, init)),
  });
};

describe('vault client against the real API', () => {
  test('a value of 1 MiB is accepted (V-3.4)', async () => {
    const client = createVaultClient({ transport: await build(), vaultKey: await createVaultKey(), vaultId: 'vault-00000000000001', seen: createSeenRevision() });
    await client.create([KEY]);
    const value = new Uint8Array(1024 * 1024).fill(7);
    const entry = { name: 'big', kind: 'file', value, description: 'd'.repeat(2000), group: 'g' } as const;
    expect(await client.update(() => [{ kind: 'put', entryId: 'e1', entry }])).toEqual({ kind: 'ok' });
    const view = await client.open();
    expect(view.kind === 'ok' && Bun.hash(view.entries[0]?.entry.value ?? '')).toBe(Bun.hash(value));
  });

  test('create, save, change, read; a second vault is refused', async () => {
    const transport = await build();
    const client = createVaultClient({ transport, vaultKey: await createVaultKey(), vaultId: 'vault-00000000000001', seen: createSeenRevision() });
    expect((await client.open()).kind).toBe('no-vault');
    expect(await client.create([KEY])).toBe(true);
    expect(await client.create([KEY])).toBe(false);
    const entry = { name: 'a', kind: 'note', value: new Uint8Array([0, 255]), description: '', group: '' } as const;
    expect(await client.update(() => [{ kind: 'put', entryId: 'e1', entry }])).toEqual({ kind: 'ok' });
    expect(await client.update(() => [{ kind: 'put', entryId: 'e1', entry: { ...entry, name: 'b' } }])).toEqual({ kind: 'ok' });
    expect(await client.open()).toEqual({ kind: 'ok', revision: 2, entries: [{ entryId: 'e1', version: 2, entry: { ...entry, name: 'b' } }] });
    expect(await transport.commit({ base: 0, manifest: 'bTA', changes: [] })).toBe(false);
    const phone = { keyId: 'k2', kind: 'device', label: 'phone', wrapped: 'dzI' } as const;
    expect(await transport.removeKey('k1')).toBe(false);
    expect(await transport.addKey(phone)).toBe(true);
    expect(await transport.addKey(phone)).toBe(false);
    expect(await transport.removeKey('k2')).toBe(true);
    expect((await transport.load())?.keys).toEqual([KEY]);
  });

  test('a key row of a kind this client does not know is left out, not an error', async () => {
    const body = { vaultId: 'v', revision: 0, manifest: 'bTA', keys: [KEY, { ...KEY, keyId: 'k2', kind: 'from the future' }], entries: [] };
    const transport = createHttpTransport({ url: 'https://secret.test', accessToken: async () => 'x', fetch: async () => Response.json(body) });
    expect((await transport.load())?.keys).toEqual([KEY]);
  });

  test('a refusal carries the status, never the request (V-2.3)', async () => {
    const transport = await build('bad-token');
    const error = await transport.load().catch((reason: unknown) => reason);
    expect(error).toBeInstanceOf(VaultHttpError);
    expect(error).toMatchObject({ status: 401 });
    expect(String(error)).not.toContain('bad-token');
  });
});
