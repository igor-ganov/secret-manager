import { describe, expect, test } from 'bun:test';
import { createMemoryTransport } from '../../features/vault/client/create-memory-transport.ts';
import { createSeenRevision } from '../../features/vault/client/seen-revision.ts';
import { createVaultClient } from '../../features/vault/client/create-vault-client.ts';
import { createVaultKey } from '../../features/vault/crypto/create-vault-key.ts';
import { importEntries } from './import-entries.ts';
import { parseImportPlan } from './import-plan.ts';

const bytes = (text: string) => new TextEncoder().encode(text);
const line = (path: string, name: string, more: object = {}) => JSON.stringify({ vault: 'personal', path, name, group: 'g', about: `why ${name}`, ...more });
const planOf = (...lines: string[]) => {
  const plan = parseImportPlan(lines.join('\n'), 'personal');
  if (!plan.ok) {
    throw new Error(plan.error);
  }
  return plan.value.entries;
};

const build = async () => {
  const transport = createMemoryTransport();
  const client = createVaultClient({ transport, vaultKey: await createVaultKey(), vaultId: 'vault-00000000000001', seen: createSeenRevision() });
  await client.create([]);
  const disk = new Map([['a.key', bytes('AAA')], ['b.key', bytes('BBB')]]);
  const reads: string[] = [];
  const readFile = async (path: string) => (reads.push(path), disk.get(path));
  const entries = async () => {
    const view = await client.open();
    return view.kind === 'ok' ? view.entries : [];
  };
  return { transport, client, disk, reads, readFile, entries };
};

describe('import plan (V-5.1, V-9.5)', () => {
  test('every line needs its vault, name, group and description', () => {
    for (const text of ['{"path":"a","name":"n","group":"g","about":"x"}', line('a', 'n', { about: '' }), line('a', 'n', { group: '' }), 'pa55word', line('a', 'n', { value: 'pa55word' })]) {
      const plan = parseImportPlan(`${line('ok', 'ok')}\n${text}`, 'personal');
      expect(plan).toMatchObject({ ok: false });
      expect(JSON.stringify(plan)).toContain('line 2');
      expect(JSON.stringify(plan)).not.toContain('pa55word');
    }
  });

  test('lines of another vault are named, not dropped in silence (V-5.5)', () => {
    const plan = parseImportPlan([line('a', 'one'), line('b', 'two', { vault: 'persnal' })].join('\n'), 'personal');
    expect(plan).toMatchObject({ ok: true, value: { skipped: [{ name: 'two', vault: 'persnal' }] } });
  });

  test('a plan without a line for this vault is refused', () => {
    expect(parseImportPlan(line('a', 'one'), 'persnal').ok).toBe(false);
    expect(parseImportPlan('', 'personal').ok).toBe(false);
  });

  test('lines of another vault are left out, two lines with one name are refused', () => {
    expect(planOf(line('a', 'one'), line('b', 'two', { vault: 'work' })).map(({ name }) => name)).toEqual(['one']);
    expect(parseImportPlan([line('a', 'one'), line('b', 'one')].join('\n'), 'personal').ok).toBe(false);
  });
});

describe('import (V-5.2 … V-5.5)', () => {
  test('saves, reads back; a repeat skips what is the same and versions what changed', async () => {
    const { client, disk, readFile, entries } = await build();
    const plan = planOf(line('a.key', 'a'), line('b.key', 'b'));
    expect(await importEntries(client, readFile, plan)).toEqual([{ name: 'a', result: 'saved' }, { name: 'b', result: 'saved' }]);
    disk.set('b.key', bytes('BB2'));
    expect(await importEntries(client, readFile, plan)).toEqual([{ name: 'a', result: 'unchanged' }, { name: 'b', result: 'saved' }]);
    expect((await entries()).map(({ version, entry }) => [entry.name, version, new TextDecoder().decode(entry.value)]).sort()).toEqual([['a', 1, 'AAA'], ['b', 2, 'BB2']]);
    expect((await entries()).map(({ entry }) => entry.description).sort()).toEqual(['why a', 'why b']);
  });

  test('a missing, empty or too large file is named and does not stop the others', async () => {
    const { client, disk, readFile } = await build();
    disk.set('empty', new Uint8Array());
    disk.set('huge', new Uint8Array(1024 * 1024 + 1));
    const plan = planOf(line('gone', 'gone'), line('empty', 'empty'), line('huge', 'huge'), line('a.key', 'a'));
    expect(await importEntries(client, readFile, plan)).toEqual([
      { name: 'gone', result: 'no-file' }, { name: 'empty', result: 'empty' }, { name: 'huge', result: 'too-large' }, { name: 'a', result: 'saved' },
    ]);
  });

  test('one refused entry does not hide or stop the others', async () => {
    const { client, readFile } = await build();
    let calls = 0;
    const update: typeof client.update = (plan) => ((calls += 1) === 1 ? Promise.reject(new Error('400')) : client.update(plan));
    expect(await importEntries({ ...client, update }, readFile, planOf(line('a.key', 'a'), line('b.key', 'b')))).toEqual([
      { name: 'a', result: 'failed' }, { name: 'b', result: 'saved' },
    ]);
  });

  test('what the server did not keep is not called saved', async () => {
    const { client, readFile } = await build();
    const forgetful = { ...client, update: async () => ({ kind: 'ok' }) as const };
    expect(await importEntries(forgetful, readFile, planOf(line('a.key', 'a')))).toEqual([{ name: 'a', result: 'not-verified' }]);
  });
});
