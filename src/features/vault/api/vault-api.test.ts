import { describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { type FakeUser, fakeIssuer } from '@igor-ganov/sso-client/testing';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { toBase64url } from '../../crypto/base64url.ts';
import { createSsoAccess } from '../access/create-sso-access.ts';
import { createVaultStore } from '../store/create-vault-store.ts';
import { createVaultApi } from './create-vault-api.ts';

const AUDIENCE = 'https://secret.test/api/vault';
const OWNER = { sub: 'owner' } as const;
const CALLBACK = 'https://secret.test/callback';
const FIRST = {
  vaultId: 'vault-00000000000001',
  manifest: 'bTA',
  keys: [{ keyId: 'k1', kind: 'recovery', label: 'paper', wrapped: 'dzE' }],
} as const;

const build = async (resource = AUDIENCE) => {
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  db.exec("INSERT INTO api_tokens (token_hash, user_id, label, created_at) VALUES ('x', 1, 'web', 0)");
  const issuer = await fakeIssuer({ user: OWNER, resources: [resource] });
  const api = createVaultApi({
    store: createVaultStore({ database: createSqliteD1(db), now: () => 1000 }),
    access: createSsoAccess({ issuer: issuer.issuer, audience: AUDIENCE, ownerSubject: 'owner', fetch: issuer.fetch }),
  });
  /* The challenge first: setUser and authorize must not be split by an await. */
  const tokenFor = async (user: FakeUser): Promise<string> => {
    const verifier = 'v'.repeat(43);
    const challenge = toBase64url(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier))));
    issuer.setUser(user);
    const query = new URLSearchParams({
      response_type: 'code', client_id: 'secret', redirect_uri: CALLBACK, scope: 'openid', state: 's', nonce: 'n',
      code_challenge: challenge, code_challenge_method: 'S256', resource,
    });
    const code = issuer.authorize(`${issuer.issuer}/authorize?${query.toString()}`).searchParams.get('code') ?? '';
    const answer = await issuer.fetch(`${issuer.issuer}/token`, {
      method: 'POST',
      body: new URLSearchParams({ grant_type: 'authorization_code', code, code_verifier: verifier, client_id: 'secret', redirect_uri: CALLBACK, resource }),
    });
    const body: unknown = await answer.json();
    return body instanceof Object && 'access_token' in body ? String(body.access_token) : '';
  };
  const call = (method: string, path: string, headers: Record<string, string>, body?: unknown): Promise<Response> =>
    api(new Request(`https://secret.test/api/vault${path}`, { method, headers, ...(body === undefined ? {} : { body: JSON.stringify(body) }) }));
  const bearer = (token: string) => ({ authorization: `Bearer ${token}` });
  return { call, bearer, tokenFor };
};

const asOwner = async () => {
  const { call, bearer, tokenFor } = await build();
  const headers = bearer(await tokenFor(OWNER));
  await call('POST', '', headers, FIRST);
  return { call, headers };
};

describe('who gets in (V-1)', () => {
  test('nobody without a token, and not with the older sessions (V-1.4)', async () => {
    const { call, bearer } = await build();
    expect((await call('GET', '', {})).status).toBe(401);
    expect((await call('GET', '', bearer('x'))).status).toBe(401);
    expect((await call('GET', '', { cookie: 'session=x' })).status).toBe(401);
  });

  test('another person of the SSO gets 403 with or without a vault there (V-1.3)', async () => {
    const { call, bearer, tokenFor } = await build();
    const stranger = bearer(await tokenFor({ sub: 'member' }));
    const before = await call('GET', '', stranger);
    await call('POST', '', bearer(await tokenFor(OWNER)), FIRST);
    const after = await call('GET', '', stranger);
    expect([before.status, after.status]).toEqual([403, 403]);
    expect(await after.text()).toBe(await before.text());
    expect((await call('POST', '', stranger, FIRST)).status).toBe(403);
  });

  test("the owner's token for another service is refused", async () => {
    const { call, bearer, tokenFor } = await build('https://dash.test');
    expect((await call('GET', '', bearer(await tokenFor(OWNER)))).status).toBe(401);
  });
});

describe('vault api', () => {
  test('creates once, then answers with the sealed state', async () => {
    const { call, bearer, tokenFor } = await build();
    const headers = bearer(await tokenFor(OWNER));
    expect((await call('GET', '', headers)).status).toBe(404);
    expect((await call('POST', '', headers, FIRST)).status).toBe(201);
    expect((await call('POST', '', headers, FIRST)).status).toBe(409);
    const answer = await call('GET', '', headers);
    expect(answer.headers.get('cache-control')).toBe('no-store');
    expect(await answer.json()).toEqual({ vaultId: FIRST.vaultId, revision: 0, manifest: 'bTA', keys: FIRST.keys, entries: [] });
  });

  test('a stale change is a 409, a repeated version too', async () => {
    const { call, headers } = await asOwner();
    const change = { base: 0, manifest: 'bTE', changes: [{ kind: 'put', entryId: 'e1', version: 1, body: 'YQ' }] };
    expect((await call('POST', '/commits', headers, change)).status).toBe(204);
    expect((await call('POST', '/commits', headers, change)).status).toBe(409);
    expect((await call('POST', '/commits', headers, { ...change, base: 1 })).status).toBe(409);
    const history: unknown = await (await call('GET', '/entries/e1/history', headers)).json();
    expect(history).toEqual({ versions: [{ entryId: 'e1', version: 1, body: 'YQ', createdAt: 1000 }] });
  });

  test('the paper key stays', async () => {
    const { call, headers } = await asOwner();
    expect((await call('POST', '/keys', headers, { ...FIRST.keys[0], keyId: 'k9' })).status).toBe(400);
    expect((await call('POST', '/keys', headers, { keyId: 'k2', kind: 'device', label: 'console', wrapped: 'dzI' })).status).toBe(204);
    expect((await call('POST', '/keys', headers, { keyId: 'k2', kind: 'device', label: 'other', wrapped: 'eA' })).status).toBe(409);
    expect((await call('DELETE', '/keys/k1', headers)).status).toBe(409);
    expect((await call('DELETE', '/keys/k2', headers)).status).toBe(204);
  });

  test.each([
    ['no keys', { ...FIRST, keys: [] }],
    ['no key on paper (V-2.4)', { ...FIRST, keys: [{ ...FIRST.keys[0], kind: 'device' }] }],
    ['text that is not base64url', { ...FIRST, manifest: 'my password is 1234' }],
    ['not an object', 'x'],
  ])('refuses %s without repeating it back (V-2.3)', async (_name, body) => {
    const { call, bearer, tokenFor } = await build();
    const answer = await call('POST', '', bearer(await tokenFor(OWNER)), body);
    expect(answer.status).toBe(400);
    expect(await answer.text()).not.toContain('1234');
  });

  test('unknown paths and broken JSON', async () => {
    const { call, headers } = await asOwner();
    expect((await call('GET', '/nope', headers)).status).toBe(404);
    expect((await call('POST', '/commits', headers)).status).toBe(400);
  });
});
