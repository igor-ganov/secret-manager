import { describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { ANSWER_MS, ASK_ID_MS, createApprovalStore, MAX_OPEN_ASKS, MAX_OPEN_TEXT, MAX_WAITING_CLIENTS, OPEN_MS } from './create-approval-store.ts';

const client = (clientId: string) => ({ clientId, label: 'laptop', publicKey: 'cHVi' });
const ask = (requestId: string, more: { readonly clientId?: string; readonly ask?: string } = {}) => ({ requestId, clientId: 'c1', ask: 'sealed', ...more });

const build = async () => {
  let time = 1000;
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  const store = createApprovalStore({ database: createSqliteD1(db), now: () => time });
  await store.addClient('v1', client('c1'));
  await store.connect('v1', 'c1', 'link');
  const texts = () => db.query('SELECT ask, answer FROM vault_asks ORDER BY request_id').all();
  return { store, db, texts, at: (next: number) => { time = next; } };
};

describe('computers that want to connect (AP-1)', () => {
  test('wait, get their link once, and are listed until they are removed', async () => {
    const { store } = await build();
    expect(await store.addClient('v1', client('c2'))).toBe('ok');
    expect(await store.addClient('v1', client('c2'))).toBe('taken');
    expect(await store.findLink('v1', 'c2')).toBe('');
    expect(await store.connect('v1', 'c2', 'first')).toBe(true);
    expect(await store.connect('v1', 'c2', 'second')).toBe(false);
    expect(await store.findLink('v1', 'c2')).toBe('first');
    expect((await store.listClients('v1')).map(({ clientId, connectedAt }) => [clientId, connectedAt])).toEqual([['c1', 1000], ['c2', 1000]]);
    expect(await store.listClients('v2')).toEqual([]);
    expect(await store.removeClient('v1', 'c2')).toBe(true);
    expect(await store.removeClient('v1', 'c2')).toBe(false);
    expect(await store.findLink('v1', 'c2')).toBeUndefined();
  });

  test('only a few wait at a time, and none longer than a day', async () => {
    const { store, db, at } = await build();
    for (const index of Array.from({ length: MAX_WAITING_CLIENTS }).keys()) {
      expect(await store.addClient('v1', client(`w${index}`))).toBe('ok');
    }
    expect(await store.addClient('v1', client('late'))).toBe('full');
    at(1000 + OPEN_MS);
    expect(await store.findLink('v1', 'w0')).toBeUndefined();
    expect(await store.connect('v1', 'w0', 'link')).toBe(false);
    expect(await store.listClients('v1')).toHaveLength(1);
    expect(await store.addClient('v1', client('late'))).toBe('ok');
    await store.sweep();
    expect(db.query('SELECT client_id FROM vault_clients ORDER BY client_id').values()).toEqual([['c1'], ['late']]);
  });
});

describe('asks (AP-2, AP-4)', () => {
  test('one is answered once, whoever comes second', async () => {
    const { store, texts } = await build();
    expect(await store.addAsk('v1', ask('r1'))).toBe('ok');
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'waiting' });
    expect(await store.listOpenAsks('v1')).toEqual([{ ...ask('r1'), createdAt: 1000 }]);
    const both = await Promise.all([store.answer('v1', 'r1', 'first'), store.answer('v1', 'r1', 'second')]);
    expect(both).toEqual([true, false]);
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'answered', answer: 'first' });
    expect(await store.listOpenAsks('v1')).toEqual([]);
    expect(texts()).toEqual([{ ask: '', answer: 'first' }]);
  });

  test('only a connected computer asks, and a removed one leaves nothing behind', async () => {
    const { store, texts } = await build();
    await store.addClient('v1', client('waiting'));
    expect(await store.addAsk('v1', ask('r1', { clientId: 'waiting' }))).toBe('not-connected');
    expect(await store.addAsk('v1', ask('r1', { clientId: 'nobody' }))).toBe('not-connected');
    expect(await store.addAsk('v2', ask('r1'))).toBe('not-connected');
    await store.addAsk('v1', ask('r1'));
    await store.removeClient('v1', 'c1');
    expect(texts()).toEqual([]);
    expect(await store.addAsk('v1', ask('r2'))).toBe('not-connected');
  });

  test('another vault neither sees, answers nor closes it', async () => {
    const { store } = await build();
    await store.addAsk('v1', ask('r1'));
    expect(await store.listOpenAsks('v2')).toEqual([]);
    expect(await store.findAsk('v2', 'r1')).toBeUndefined();
    expect(await store.answer('v2', 'r1', 'x')).toBe(false);
    await store.closeAsk('v2', 'r1');
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'waiting' });
  });

  test('a collected answer is gone, and the id cannot be used again', async () => {
    const { store, texts } = await build();
    await store.addAsk('v1', ask('r1'));
    await store.answer('v1', 'r1', 'answer');
    await store.closeAsk('v1', 'r1');
    expect(texts()).toEqual([{ ask: '', answer: '' }]);
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'ended' });
    expect(await store.addAsk('v1', ask('r1'))).toBe('taken');
    expect(await store.answer('v1', 'r1', 'again')).toBe(false);
  });

  test('one taken back cannot be answered any more', async () => {
    const { store } = await build();
    await store.addAsk('v1', ask('r1'));
    await store.closeAsk('v1', 'r1');
    expect(await store.listOpenAsks('v1')).toEqual([]);
    expect(await store.answer('v1', 'r1', 'late')).toBe(false);
  });

  test('an answer ends 10 minutes after it was given (AP-4.2)', async () => {
    const { store, texts, at } = await build();
    await store.addAsk('v1', ask('r1'));
    at(5000);
    await store.answer('v1', 'r1', 'answer');
    at(5000 + ANSWER_MS - 1);
    await store.sweep();
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'answered', answer: 'answer' });
    at(5000 + ANSWER_MS);
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'ended' });
    await store.sweep();
    expect(texts()).toEqual([{ ask: '', answer: '' }]);
  });

  test('an ask without an answer ends after a day (AP-2.4), its id a day later', async () => {
    const { store, texts, at } = await build();
    await store.addAsk('v1', ask('r1'));
    at(1000 + OPEN_MS - 1);
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'waiting' });
    at(1000 + OPEN_MS);
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'ended' });
    expect(await store.listOpenAsks('v1')).toEqual([]);
    expect(await store.answer('v1', 'r1', 'late')).toBe(false);
    await store.sweep();
    expect(texts()).toEqual([{ ask: '', answer: '' }]);
    expect(await store.addAsk('v1', ask('r1'))).toBe('taken');
    at(1000 + ASK_ID_MS);
    await store.sweep();
    expect(texts()).toEqual([]);
  });

  test('a limited number, and a limited size of all together', async () => {
    const { store } = await build();
    for (const index of Array.from({ length: MAX_OPEN_ASKS }).keys()) {
      expect(await store.addAsk('v1', ask(`r${index}`))).toBe('ok');
    }
    expect(await store.addAsk('v1', ask('more'))).toBe('full');
    await store.closeAsk('v1', 'r0');
    const left = MAX_OPEN_TEXT - (MAX_OPEN_ASKS - 1) * 'sealed'.length;
    expect(await store.addAsk('v1', ask('more', { ask: 'a'.repeat(left + 1) }))).toBe('full');
    expect(await store.addAsk('v1', ask('more', { ask: 'a'.repeat(left) }))).toBe('ok');
  });
});
