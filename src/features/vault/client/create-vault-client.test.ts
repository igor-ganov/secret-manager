import { describe, expect, test } from 'bun:test';
import { createVaultKey } from '../crypto/create-vault-key.ts';
import { createMemoryTransport } from './create-memory-transport.ts';
import { createSeenRevision } from './seen-revision.ts';
import { createVaultClient } from './create-vault-client.ts';
import type { VaultEntry } from './vault-entry.ts';

const bytes = (text: string) => new TextEncoder().encode(text);
const entry = (name: string, more: Partial<VaultEntry> = {}): VaultEntry => ({
  name, kind: 'password', value: bytes(`value of ${name}`), description: `why ${name}`, group: 'servers', ...more,
});

const build = async () => {
  const transport = createMemoryTransport();
  const vaultKey = await createVaultKey();
  const vaultId = 'vault-00000000000001';
  const connect = (seen = createSeenRevision()) => createVaultClient({ transport, vaultKey, vaultId, seen });
  await connect().create([]);
  return { transport, vaultKey, vaultId, connect };
};

const names = async (client: ReturnType<typeof createVaultClient>) => {
  const opened = await client.open();
  return opened.kind === 'ok' ? opened.entries.map(({ entry: { name } }) => name).sort() : opened.kind;
};

describe('vault client (V-2, V-3)', () => {
  test('what one device saves, another one reads byte for byte', async () => {
    const { connect } = await build();
    const value = Uint8Array.from({ length: 256 }, (_, index) => index);
    const full = entry('ssh', { kind: 'file', value, login: 'root', address: 'https://a.test', expires: '2027-01-01' });
    expect(await connect().update(() => [{ kind: 'put', entryId: 'e1', entry: full }])).toEqual({ kind: 'ok' });
    const opened = await connect().open();
    expect(opened).toEqual({ kind: 'ok', revision: 1, entries: [{ entryId: 'e1', version: 1, entry: full }] });
  });

  test('the server sees no name, description, group or value (V-2.1)', async () => {
    const { connect, transport } = await build();
    await connect().update(() => [{ kind: 'put', entryId: 'e1', entry: entry('mailbox') }]);
    const stored = JSON.stringify(await transport.load());
    for (const word of ['mailbox', 'why', 'servers', btoa('mailbox').slice(0, 8)]) {
      expect(stored).not.toContain(word);
    }
  });

  test('changing and removing', async () => {
    const { connect } = await build();
    const client = connect();
    await client.update(() => [{ kind: 'put', entryId: 'e1', entry: entry('a') }, { kind: 'put', entryId: 'e2', entry: entry('b') }]);
    await client.update(() => [{ kind: 'put', entryId: 'e1', entry: entry('a2') }, { kind: 'remove', entryId: 'e2' }]);
    expect(await names(connect())).toEqual(['a2']);
  });

  test('two devices at once: the later one works from the new state, nothing is lost', async () => {
    const { connect, transport, vaultKey, vaultId } = await build();
    const waiting = [() => connect().update(() => [{ kind: 'put', entryId: 'theirs', entry: entry('theirs') }])];
    const racing = createVaultClient({
      transport: {
        ...transport,
        commit: async (commit) => {
          await waiting.pop()?.();
          return transport.commit(commit);
        },
      },
      vaultKey,
      vaultId,
      seen: createSeenRevision(),
    });
    const known: (readonly string[])[] = [];
    const saved = await racing.update((entries) => {
      known.push(entries.map(({ entryId }) => entryId));
      return [{ kind: 'put', entryId: 'mine', entry: entry('mine') }];
    });
    expect(saved).toEqual({ kind: 'ok' });
    expect(known).toEqual([[], ['theirs']]);
    expect(await names(connect())).toEqual(['mine', 'theirs']);
  });

  test('an older state than this device has seen is refused, for reading and for writing', async () => {
    const { connect, transport } = await build();
    const seen = createSeenRevision();
    const before = await transport.load();
    await connect(seen).update(() => [{ kind: 'put', entryId: 'e1', entry: entry('a') }]);
    transport.replace(before);
    expect((await connect(seen).open()).kind).toBe('rolled-back');
    expect((await connect(seen).update(() => [{ kind: 'remove', entryId: 'e1' }])).kind).toBe('rolled-back');
  });

  test('a hidden, added or swapped row is noticed', async () => {
    const { connect, transport } = await build();
    await connect().update(() => [{ kind: 'put', entryId: 'e1', entry: entry('a') }, { kind: 'put', entryId: 'e2', entry: entry('b') }]);
    const state = await transport.load();
    if (state === undefined) {
      throw new Error('no vault');
    }
    const [first, second] = state.entries;
    if (first === undefined || second === undefined) {
      throw new Error('two entries expected');
    }
    for (const entries of [[first], [first, second, { ...second, entryId: 'e3' }], [{ ...first, body: second.body }, second], [{ ...first, version: 2 }, second]]) {
      transport.replace({ ...state, entries });
      expect((await connect().open()).kind).toBe('tampered');
    }
  });

  test('a wrong key opens nothing; no vault is said plainly', async () => {
    const { transport, vaultId } = await build();
    const wrong = createVaultClient({ transport, vaultId, vaultKey: await createVaultKey(), seen: createSeenRevision() });
    expect((await wrong.open()).kind).toBe('unreadable');
    transport.replace(undefined);
    expect((await wrong.open()).kind).toBe('no-vault');
  });
});
