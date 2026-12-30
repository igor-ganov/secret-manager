import { describe, expect, spyOn, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { fakeIssuer, type FakeUser } from '@igor-ganov/sso-client/testing';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { toBase64url } from '../../crypto/base64url.ts';
import { createSsoAccess } from '../access/create-sso-access.ts';
import { createVaultApi } from '../api/create-vault-api.ts';
import { createPushStore } from '../push/create-push-store.ts';
import { createVaultStore } from '../store/create-vault-store.ts';
import { createApprovalRoutes } from './approval-routes.ts';
import { createApprovalStore } from './create-approval-store.ts';

const AUDIENCE = 'https://secret.test/api/vault';
const CALLBACK = 'https://secret.test/callback';
const OWNER = { sub: 'owner' } as const;
const VAULT = 'vault-00000000000001';
const POINT = 'B'.repeat(87);
const COMPUTER = { clientId: 'c1', label: 'laptop', publicKey: POINT, commit: 'P'.repeat(43) } as const;
const MEETING = { phoneKey: POINT, phoneNonce: 'N'.repeat(43) } as const;
const NONCE = { nonce: 'C'.repeat(43) } as const;
const ASK = { requestId: 'r1', clientId: 'c1', ask: 'c2VhbGVk' } as const;
const ADDRESS = { pushId: 'p1', endpoint: 'https://fcm.googleapis.com/fcm/send/x', p256dh: POINT, auth: 'A'.repeat(22) } as const;

const build = async () => {
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  const database = createSqliteD1(db);
  const issuer = await fakeIssuer({ user: OWNER, resources: [AUDIENCE] });
  const told: string[] = [];
  const late: string[] = [];
  const work: Promise<unknown>[] = [];
  const now = () => 1000;
  const api = createVaultApi({
    store: createVaultStore({ database, now }),
    access: createSsoAccess({ issuer: issuer.issuer, audience: AUDIENCE, ownerSubject: OWNER.sub, fetch: issuer.fetch }),
    more: createApprovalRoutes({
      store: createApprovalStore({ database, now }),
      push: createPushStore({ database, now }),
      pushKey: 'server-key',
      notifier: { tell: async (vaultId, news) => void told.push(`${vaultId} ${news}`), tellLate: async (vaultId, newsOf) => void late.push(`${vaultId} ${await newsOf()}`) },
      now,
    }),
  });
  const headersOf = async (user: FakeUser): Promise<Record<string, string>> => {
    const verifier = 'v'.repeat(43);
    const challenge = toBase64url(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier))));
    issuer.setUser(user);
    const query = new URLSearchParams({
      response_type: 'code', client_id: 'secret', redirect_uri: CALLBACK, scope: 'openid', state: 's', nonce: 'n',
      code_challenge: challenge, code_challenge_method: 'S256', resource: AUDIENCE,
    });
    const code = issuer.authorize(`${issuer.issuer}/authorize?${query.toString()}`).searchParams.get('code') ?? '';
    const answer = await issuer.fetch(`${issuer.issuer}/token`, {
      method: 'POST',
      body: new URLSearchParams({ grant_type: 'authorization_code', code, code_verifier: verifier, client_id: 'secret', redirect_uri: CALLBACK, resource: AUDIENCE }),
    });
    const body: unknown = await answer.json();
    return { authorization: `Bearer ${body instanceof Object && 'access_token' in body ? String(body.access_token) : ''}` };
  };
  const as = (headers: Record<string, string>) => (method: string, path: string, body?: unknown): Promise<Response> =>
    api(
      new Request(`${AUDIENCE}${path}`, { method, headers, ...(body === undefined ? {} : { body: JSON.stringify(body) }) }),
      (one) => void work.push(one),
    );
  const owner = as(await headersOf(OWNER));
  await owner('POST', '', { vaultId: VAULT, manifest: 'bTA', keys: [{ keyId: 'k1', kind: 'recovery', label: 'paper', wrapped: 'dzE' }] });
  return { owner, stranger: as(await headersOf({ sub: 'member' })), nobody: as({}), told, late, work };
};

type Owner = Awaited<ReturnType<typeof build>>['owner'];
const meet = async (owner: Owner, clientId: string) => {
  await owner('PUT', `/clients/${clientId}/meeting`, MEETING);
  await owner('PUT', `/clients/${clientId}/nonce`, NONCE);
};

const connected = async () => {
  const world = await build();
  await world.owner('POST', '/clients', COMPUTER);
  await meet(world.owner, 'c1');
  await world.owner('PUT', '/clients/c1/link', { wrapped: 'bGluaw' });
  return world;
};

const EVERY_ROUTE: readonly (readonly [string, string, unknown?])[] = [
  ['POST', '/clients', COMPUTER], ['GET', '/clients'], ['GET', '/clients/c1'], ['PUT', '/clients/c1/meeting', MEETING], ['PUT', '/clients/c1/nonce', NONCE], ['PUT', '/clients/c1/link', { wrapped: 'eA' }], ['DELETE', '/clients/c1'],
  ['POST', '/asks', { ...ASK, requestId: 'r2' }], ['GET', '/asks'], ['GET', '/asks/r1'], ['PUT', '/asks/r1/answer', { answer: 'eA' }], ['DELETE', '/asks/r1'],
  ['GET', '/push'], ['PUT', '/push', ADDRESS], ['DELETE', '/push/p1'],
];

describe('approval api', () => {
  test('strangers and requests without a token get the same refusal, whatever is there', async () => {
    const { owner, stranger, nobody } = await connected();
    await owner('POST', '/asks', ASK);
    const refusals = await Promise.all(
      EVERY_ROUTE.map(async ([method, path, body]) => {
        const [theirs, none, missing] = [await stranger(method, path, body), await nobody(method, path, body), await stranger(method, '/nope')];
        return [theirs.status, none.status, (await theirs.text()) === (await missing.text())];
      }),
    );
    expect(refusals).toEqual(EVERY_ROUTE.map(() => [403, 401, true]));
    expect(await (await owner('GET', '/asks/r1')).json()).toEqual({ state: 'waiting' });
  });

  test('a computer connects: it waits, meets the phone, gives its nonce, and reads the link', async () => {
    const { owner, told, work } = await build();
    const asked = await owner('POST', '/clients', COMPUTER);
    expect([asked.status, await asked.json()]).toEqual([201, { vaultId: VAULT }]);
    await Promise.all(work);
    expect(told).toEqual([`${VAULT} connect`]);
    const row = { ...COMPUTER, phoneKey: '', phoneNonce: '', nonce: '', createdAt: 1000, seenAt: 1000, connectedAt: 0 };
    expect(await (await owner('GET', '/clients')).json()).toEqual({ now: 1000, clients: [row] });
    expect(await (await owner('GET', '/clients/c1')).json()).toEqual({ vaultId: VAULT, phoneKey: '', phoneNonce: '', wrapped: '' });
    expect((await owner('PUT', '/clients/c1/nonce', NONCE)).status).toBe(409);
    expect((await owner('PUT', '/clients/c1/link', { wrapped: 'bGluaw' })).status).toBe(409);
    expect((await owner('PUT', '/clients/c1/meeting', MEETING)).status).toBe(204);
    expect(await (await owner('GET', '/clients/c1')).json()).toEqual({ vaultId: VAULT, ...MEETING, wrapped: '' });
    expect((await owner('PUT', '/clients/c1/nonce', NONCE)).status).toBe(204);
    expect((await owner('PUT', '/clients/c1/meeting', { ...MEETING, phoneNonce: 'M'.repeat(43) })).status).toBe(409);
    expect(await (await owner('GET', '/clients')).json()).toEqual({ now: 1000, clients: [{ ...row, ...MEETING, ...NONCE }] });
    expect((await owner('PUT', '/clients/c1/link', { wrapped: 'bGluaw' })).status).toBe(204);
    expect((await owner('PUT', '/clients/c1/link', { wrapped: 'b3RoZXI' })).status).toBe(409);
    expect(await (await owner('GET', '/clients/c1')).json()).toEqual({ vaultId: VAULT, ...MEETING, wrapped: 'bGluaw' });
    expect((await owner('DELETE', '/clients/c1')).status).toBe(204);
    expect((await owner('DELETE', '/clients/c1')).status).toBe(404);
    expect((await owner('GET', '/clients/c1')).status).toBe(404);
  });

  test('an ask goes to the phone and its answer back, once', async () => {
    const { owner, told, work } = await connected();
    told.length = 0;
    expect((await owner('POST', '/asks', ASK)).status).toBe(204);
    expect((await owner('POST', '/asks', ASK)).status).toBe(409);
    await Promise.all(work);
    expect(told).toEqual([`${VAULT} ask`]);
    expect(await (await owner('GET', '/asks')).json()).toEqual({ asks: [{ ...ASK, createdAt: 1000 }] });
    expect((await owner('PUT', '/asks/r1/answer', { answer: 'eWVz' })).status).toBe(204);
    expect((await owner('PUT', '/asks/r1/answer', { answer: 'bm8' })).status).toBe(409);
    expect(await (await owner('GET', '/asks/r1')).json()).toEqual({ state: 'answered', answer: 'eWVz' });
    expect((await owner('DELETE', '/asks/r1')).status).toBe(204);
    expect(await (await owner('GET', '/asks/r1')).json()).toEqual({ state: 'ended' });
    expect((await owner('GET', '/asks/r9')).status).toBe(404);
    expect((await owner('PUT', '/asks/r9/answer', { answer: 'eA' })).status).toBe(409);
  });

  test('the phone is told that a computer wants into the terminal, and the server learns no more (AP-9.2)', async () => {
    const { owner, told, late, work } = await connected();
    told.length = 0;
    const terminal = { ...ASK, kind: 'terminal' } as const;
    expect((await owner('POST', '/asks', { ...ASK, kind: 'read' })).status).toBe(400);
    expect((await owner('POST', '/asks', terminal)).status).toBe(204);
    await owner('GET', '/asks/r1');
    await owner('GET', '/clients/c1');
    await Promise.all(work);
    expect([told, late]).toEqual([[`${VAULT} terminal`], [`${VAULT} terminal`]]);
    expect(await (await owner('GET', '/asks')).json()).toEqual({ asks: [{ ...terminal, createdAt: 1000 }] });
    await owner('POST', '/asks', { ...ASK, requestId: 'r2' });
    await owner('GET', '/asks/r1');
    await Promise.all(work);
    expect(late.at(-1)).toBe(`${VAULT} ask`);
  });

  test('a computer that still waits makes up for a notification that was held back', async () => {
    const { owner, late, work } = await connected();
    const seen = async () => { await Promise.all(work); return late.splice(0); };
    await owner('GET', '/clients/c1');
    expect(await seen()).toEqual([]);
    await owner('POST', '/clients', { ...COMPUTER, clientId: 'c2', label: 'other' });
    await owner('GET', '/clients/c2');
    expect(await seen()).toEqual([`${VAULT} connect`]);
    await owner('POST', '/asks', ASK);
    await owner('GET', '/clients/c2');
    await owner('GET', '/asks/r1');
    expect(await seen()).toEqual([`${VAULT} ask`, `${VAULT} ask`]);
    await owner('PUT', '/clients/c2/meeting', MEETING);
    await owner('DELETE', '/asks/r1');
    await owner('GET', '/clients/c2');
    await owner('GET', '/asks/r1');
    expect(await seen()).toEqual([]);
  });

  test('a name in use, and one that would not be read as it is written', async () => {
    const { owner } = await connected();
    expect((await owner('POST', '/clients', { ...COMPUTER, clientId: 'c2', label: 'Laptop' })).status).toBe(422);
    for (const label of ['', ' laptop', 'laptop ', 'lap\u200btop', 'lap\ntop', 'lap\u202etop', 'a  b', 'lap\u3164top', 'laptop\ufe0f', 'x'.repeat(101)]) {
      expect([label, (await owner('POST', '/clients', { ...COMPUTER, clientId: 'c2', label })).status]).toEqual([label, 400]);
    }
    expect((await owner('POST', '/clients', { ...COMPUTER, clientId: 'c2', label: 'Büro 2', commit: 'short' })).status).toBe(400);
    expect((await owner('POST', '/clients', { ...COMPUTER, clientId: 'c2', label: 'Büro 2' })).status).toBe(201);
  });

  test('a computer that is not connected cannot ask; too many are told apart', async () => {
    const { owner } = await build();
    expect((await owner('POST', '/asks', ASK)).status).toBe(404);
    const waiting: number[] = [];
    for (const clientId of ['a', 'b', 'c', 'd', 'e', 'f']) {
      waiting.push((await owner('POST', '/clients', { ...COMPUTER, clientId })).status);
    }
    expect(waiting).toEqual([201, 201, 201, 201, 201, 429]);
    expect((await owner('POST', '/asks', { ...ASK, clientId: 'a' })).status).toBe(404);
    await meet(owner, 'a');
    await owner('PUT', '/clients/a/link', { wrapped: 'bGluaw' });
    const asks = Array.from({ length: 21 }, (_, index) => ({ ...ASK, clientId: 'a', requestId: `r${index}` }));
    const statuses = await Promise.all(asks.map(async (ask) => (await owner('POST', '/asks', ask)).status));
    expect(statuses.sort()).toEqual([...Array.from({ length: 20 }, () => 204), 429]);
  });

  test('the address for notifications', async () => {
    const { owner } = await build();
    expect(await (await owner('GET', '/push')).json()).toEqual({ publicKey: 'server-key' });
    expect((await owner('PUT', '/push', ADDRESS)).status).toBe(204);
    expect((await owner('PUT', '/push', { ...ADDRESS, endpoint: 'https://127.0.0.1/x' })).status).toBe(400);
    expect((await owner('DELETE', '/push/p1')).status).toBe(204);
  });

  test('nothing wrong is repeated back or logged (V-2.3)', async () => {
    const { owner } = await connected();
    const log = spyOn(console, 'error').mockImplementation(() => undefined);
    const wrong: readonly (readonly [string, string, unknown])[] = [
      ['POST', '/asks', { ...ASK, ask: 'my password is hunter2' }],
      ['POST', '/asks', { ...ASK, reason: 'hunter2' }],
      ['POST', '/clients', { ...COMPUTER, publicKey: 'hunter2' }],
      ['PUT', '/clients/c1/link', { wrapped: 'hunter2 !' }],
      ['PUT', '/clients/c1/meeting', { ...MEETING, phoneNonce: 'hunter2' }],
      ['PUT', '/clients/c1/nonce', { nonce: 'hunter2' }],
      ['PUT', '/asks/r1/answer', { answer: { value: 'hunter2' } }],
    ];
    for (const [method, path, body] of wrong) {
      const answer = await owner(method, path, body);
      expect([answer.status, (await answer.text()).includes('hunter2')]).toEqual([400, false]);
    }
    expect(log).not.toHaveBeenCalled();
    log.mockRestore();
  });
});
