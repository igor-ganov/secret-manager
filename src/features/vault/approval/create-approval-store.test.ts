import { describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { OPEN_MS } from './approval-messages.ts';
import { ANSWER_MS, ASK_ID_MS, createApprovalStore, MAX_ASKS, MAX_CONNECTED, MAX_TEXT, MAX_WAITING_CLIENTS } from './create-approval-store.ts';

const client = (clientId: string, label = `computer ${clientId}`) => ({ clientId, label, publicKey: 'cHVi', commit: 'Y29tbWl0' });
const MEETING = { phoneKey: 'cGhvbmU', phoneNonce: 'bnA' } as const;
const ask = (requestId: string, more: { readonly clientId?: string; readonly ask?: string } = {}) => ({ requestId, clientId: 'c1', ask: 'sealed', ...more });

const build = async () => {
  let time = 1000;
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  const real = createApprovalStore({ database: createSqliteD1(db), now: () => time });
  /* With the steps that come before a link. */
  const connect = async (vaultId: string, clientId: string, wrapped: string) => {
    await real.meet(vaultId, clientId, MEETING);
    await real.reveal(vaultId, clientId, 'bmM');
    return real.connect(vaultId, clientId, wrapped);
  };
  const store = { ...real, connect };
  await store.addClient('v1', client('c1'));
  await connect('v1', 'c1', 'link');
  const texts = () => db.query('SELECT ask, answer FROM vault_asks ORDER BY request_id').all();
  return { store, real, db, texts, at: (next: number) => { time = next; } };
};

describe('computers that want to connect (AP-1)', () => {
  test('wait, get their link once, and are listed until they are removed', async () => {
    const { store } = await build();
    expect(await store.addClient('v1', client('c2'))).toBe('ok');
    expect(await store.addClient('v1', client('c2'))).toBe('taken');
    expect(await store.lookForLink('v1', 'c2')).toEqual({ phoneKey: '', phoneNonce: '', wrapped: '' });
    expect(await store.connect('v1', 'c2', 'first')).toBe('ok');
    expect(await store.connect('v1', 'c2', 'second')).toBe('not-waiting');
    expect(await store.lookForLink('v1', 'c2')).toEqual({ ...MEETING, wrapped: 'first' });
    expect((await store.listClients('v1')).map(({ clientId, connectedAt }) => [clientId, connectedAt])).toEqual([['c1', 1000], ['c2', 1000]]);
    expect(await store.listClients('v2')).toEqual([]);
    expect(await store.removeClient('v1', 'c2')).toBe(true);
    expect(await store.removeClient('v1', 'c2')).toBe(false);
    expect(await store.lookForLink('v1', 'c2')).toBeUndefined();
  });

  test('a meeting may be replaced until the nonce is there; the nonce comes once, after a meeting', async () => {
    const { store, real, at } = await build();
    await store.addClient('v1', client('c2'));
    const other = { phoneKey: 'b3RoZXI', phoneNonce: 'eA' };
    expect(await real.reveal('v1', 'c2', 'bmM')).toBe(false);
    expect(await real.connect('v1', 'c2', 'link')).toBe('not-waiting');
    expect([await real.meet('v1', 'c2', MEETING), await real.meet('v1', 'c2', other), await real.meet('v1', 'c2', MEETING)]).toEqual([true, true, true]);
    expect(await real.connect('v1', 'c2', 'link')).toBe('not-waiting');
    expect([await real.reveal('v1', 'c2', 'bmM'), await real.reveal('v1', 'c2', 'bmM'), await real.reveal('v1', 'c2', 'eA')]).toEqual([true, true, false]);
    expect([await real.meet('v1', 'c2', MEETING), await real.meet('v1', 'c2', other), await real.meet('v1', 'c2', { ...MEETING, phoneNonce: 'eA' })]).toEqual([true, false, false]);
    expect((await store.listClients('v1')).find(({ clientId }) => clientId === 'c2')).toMatchObject({ ...MEETING, nonce: 'bmM', commit: 'Y29tbWl0' });
    expect(await real.connect('v1', 'c2', 'link')).toBe('ok');
    expect([await real.meet('v1', 'c2', MEETING), await real.reveal('v1', 'c2', 'bmM')]).toEqual([false, false]);
    await store.addClient('v1', client('late'));
    await real.meet('v1', 'late', MEETING);
    at(1000 + OPEN_MS);
    expect([await real.meet('v1', 'late', MEETING), await real.reveal('v1', 'late', 'bmM')]).toEqual([false, false]);
  });

  test('the phone learns when a waiting computer looked last', async () => {
    const { store, at } = await build();
    await store.addClient('v1', client('c2'));
    const seen = async () => (await store.listClients('v1')).map(({ clientId, seenAt }) => [clientId, seenAt]);
    at(5000);
    await store.lookForLink('v2', 'c2');
    await store.lookForLink('v1', 'c1');
    expect(await seen()).toEqual([['c1', 1000], ['c2', 1000]]);
    await store.lookForLink('v1', 'c2');
    expect(await seen()).toEqual([['c1', 1000], ['c2', 5000]]);
  });

  test('only a few wait at a time, and none longer than a day', async () => {
    const { store, db, at } = await build();
    for (const index of Array.from({ length: MAX_WAITING_CLIENTS }).keys()) {
      expect(await store.addClient('v1', client(`w${index}`))).toBe('ok');
    }
    expect(await store.addClient('v1', client('late'))).toBe('full');
    at(1000 + OPEN_MS);
    expect(await store.lookForLink('v1', 'w0')).toBeUndefined();
    expect(await store.connect('v1', 'w0', 'link')).toBe('not-waiting');
    expect(await store.listClients('v1')).toHaveLength(1);
    expect(await store.addClient('v1', client('late'))).toBe('ok');
    await store.sweep();
    expect(db.query('SELECT client_id FROM vault_computers ORDER BY client_id').values()).toEqual([['c1'], ['late']]);
  });

  test('the name of a connected computer is not given to another one, also not in other letters', async () => {
    const { store } = await build();
    await store.addClient('v1', client('a', 'Laptop'));
    await store.addClient('v1', client('b', 'laptop'));
    expect(await store.connect('v1', 'a', 'link')).toBe('ok');
    expect(await store.connect('v1', 'b', 'link')).toBe('named');
    expect(await store.addClient('v1', client('c', 'LAPTOP'))).toBe('named');
    expect(await store.addClient('v1', client('c', '\uff2captop'))).toBe('named');
    await store.addClient('v1', client('d', 'БЮРО'));
    await store.connect('v1', 'd', 'link');
    expect(await store.addClient('v1', client('c', 'бюро'))).toBe('named');
    expect(await store.addClient('v1', client('a', 'Laptop'))).toBe('taken');
    expect(await store.addClient('v2', client('c', 'Laptop'))).toBe('ok');
    await store.removeClient('v1', 'a');
    expect(await store.connect('v1', 'b', 'link')).toBe('ok');
  });

  test('a limited number is connected at a time', async () => {
    const { store } = await build();
    for (const index of Array.from({ length: MAX_CONNECTED - 1 }).keys()) {
      await store.addClient('v1', client(`n${index}`));
      expect(await store.connect('v1', `n${index}`, 'link')).toBe('ok');
    }
    await store.addClient('v1', client('more'));
    expect(await store.connect('v1', 'more', 'link')).toBe('full');
    await store.removeClient('v1', 'n0');
    expect(await store.connect('v1', 'more', 'link')).toBe('ok');
  });
});

describe('asks (AP-2, AP-4)', () => {
  test('one is answered once, whoever comes second', async () => {
    const { store, texts } = await build();
    expect(await store.addAsk('v1', ask('r1'))).toBe('ok');
    expect(await store.findAsk('v1', 'r1')).toEqual({ state: 'waiting' });
    expect(await store.listOpenAsks('v1')).toEqual([{ ...ask('r1'), createdAt: 1000 }]);
    const both = await Promise.all([store.answer('v1', 'r1', 'first'), store.answer('v1', 'r1', 'second')]);
    expect(both).toEqual(['ok', 'not-open']);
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
    expect(await store.answer('v2', 'r1', 'x')).toBe('not-open');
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
    expect(await store.answer('v1', 'r1', 'again')).toBe('not-open');
  });

  test('one taken back cannot be answered any more', async () => {
    const { store } = await build();
    await store.addAsk('v1', ask('r1'));
    await store.closeAsk('v1', 'r1');
    expect(await store.listOpenAsks('v1')).toEqual([]);
    expect(await store.answer('v1', 'r1', 'late')).toBe('not-open');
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
    expect(await store.answer('v1', 'r1', 'late')).toBe('not-open');
    await store.sweep();
    expect(texts()).toEqual([{ ask: '', answer: '' }]);
    expect(await store.addAsk('v1', ask('r1'))).toBe('taken');
    at(1000 + ASK_ID_MS);
    await store.sweep();
    expect(texts()).toEqual([]);
  });

  test('a limited number for each computer; answered and closed ones count until they are swept', async () => {
    const { store, at } = await build();
    await store.addClient('v1', client('c2'));
    await store.connect('v1', 'c2', 'link');
    for (const index of Array.from({ length: MAX_ASKS }).keys()) {
      expect(await store.addAsk('v1', ask(`r${index}`))).toBe('ok');
    }
    expect(await store.addAsk('v1', ask('more'))).toBe('full');
    expect(await store.addAsk('v1', ask('other', { clientId: 'c2' }))).toBe('ok');
    await store.answer('v1', 'r0', 'answer');
    await store.closeAsk('v1', 'r0');
    await store.closeAsk('v1', 'r1');
    expect(await store.addAsk('v1', ask('more'))).toBe('full');
    at(1000 + ANSWER_MS);
    expect(await store.addAsk('v1', ask('more'))).toBe('ok');
  });

  test('a limited size for each computer, of its asks and the answers to them', async () => {
    const { store, at } = await build();
    await store.addClient('v1', client('c2'));
    await store.connect('v1', 'c2', 'link');
    expect(await store.addAsk('v1', ask('r1', { ask: 'a'.repeat(MAX_TEXT - 9) }))).toBe('ok');
    expect(await store.addAsk('v1', ask('r2', { ask: 'a'.repeat(10) }))).toBe('full');
    expect(await store.addAsk('v1', ask('r2', { ask: 'a'.repeat(9) }))).toBe('ok');
    expect(await store.addAsk('v1', ask('r3', { clientId: 'c2', ask: 'a'.repeat(10) }))).toBe('ok');
    expect(await store.answer('v1', 'r2', 'b'.repeat(10))).toBe('full');
    expect(await store.answer('v1', 'r2', 'b'.repeat(9))).toBe('ok');
    at(1000 + ANSWER_MS);
    expect(await store.addAsk('v1', ask('r4', { ask: 'a' }))).toBe('full');
    await store.sweep();
    expect(await store.addAsk('v1', ask('r4', { ask: 'a' }))).toBe('ok');
  });

  test('the phone gets the small ones first when all together are too large for one answer', async () => {
    const { store, at } = await build();
    await store.addClient('v1', client('c2'));
    await store.connect('v1', 'c2', 'link');
    await store.addAsk('v1', ask('large', { ask: 'a'.repeat(MAX_TEXT) }));
    at(2000);
    await store.addAsk('v1', ask('small', { clientId: 'c2' }));
    expect((await store.listOpenAsks('v1')).map(({ requestId }) => requestId)).toEqual(['small']);
    await store.closeAsk('v1', 'small');
    expect((await store.listOpenAsks('v1')).map(({ requestId }) => requestId)).toEqual(['large']);
  });
});

describe('requests for the terminal (AP-9.2)', () => {
  const terminal = { ...ask('r1'), kind: 'terminal' } as const;

  test('keep their kind, and only they have one', async () => {
    const { store } = await build();
    expect(await store.openNews('v1')).toBeUndefined();
    await store.addAsk('v1', terminal);
    expect(await store.openNews('v1')).toBe('terminal');
    await store.addAsk('v1', ask('r2'));
    expect(await store.listOpenAsks('v1')).toEqual([{ ...terminal, createdAt: 1000 }, { ...ask('r2'), createdAt: 1000 }]);
    expect(await store.openNews('v1')).toBe('ask');
    await store.closeAsk('v1', 'r2');
    expect(await store.openNews('v1')).toBe('terminal');
  });

  test('an id that is taken does not change the kind of the first request', async () => {
    const { store } = await build();
    await store.addAsk('v1', ask('r1'));
    expect(await store.addAsk('v1', terminal)).toBe('taken');
    expect(await store.listOpenAsks('v1')).toEqual([{ ...ask('r1'), createdAt: 1000 }]);
  });

  test('nothing of the kind stays when the request or its computer is gone', async () => {
    const { store, db, at } = await build();
    const kinds = () => db.query('SELECT request_id FROM vault_ask_kinds').all().length;
    await store.addAsk('v1', terminal);
    expect(kinds()).toBe(1);
    at(1000 + ASK_ID_MS);
    await store.sweep();
    expect(kinds()).toBe(0);
    await store.addAsk('v1', { ...terminal, requestId: 'r3' });
    await store.removeClient('v1', 'c1');
    expect(kinds()).toBe(0);
  });
});
