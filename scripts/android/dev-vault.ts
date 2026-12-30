/* A vault with made-up entries and a stand-in for the SSO, for the `local`
   build of the phone's application:
     bun run scripts/android/dev-vault.ts
     adb reverse tcp:8799 tcp:8799 && adb reverse tcp:8798 tcp:8798
   Everything is in memory and listens on this computer only. For tests:
     POST /dev/pair       a new pairing code
     POST /dev/approve    a computer lets the asking phones in
     POST /dev/approve/wrong   the same with a key that does not fit
     POST /dev/drop       the server forgets the requests, as after an hour
     POST /dev/change     another device adds an entry
     POST /dev/connect    a computer asks to connect (?label=) and answers the phone;
                          ?forged= with a wrong commitment, ?silent= not at all
     POST /dev/ask/read   it asks for entries (?names=a,b), also: list, save (?name=&value=),
                          sign-in (?services=https://a,https://b&permissions=&hours=&new=),
                          member-link (?look=new|made|over|twin|gone),
                          terminal (?pinned=<hash>),
                          broken (does not open); each with ?program=&reason=&hoursAgo=
     GET  /dev/asked      the computers with their codes, and the answers as they read them
     GET  /dev/releases   a newer version of the application
     POST /dev/lie/old    the server shows an older state (also: tampered, broken, none) */
import { Database } from 'bun:sqlite';
import { fakeIssuer } from '@igor-ganov/sso-client/testing';
import { z } from 'zod';
import { fromBase64url, randomBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { createSqliteD1 } from '../../src/features/cloudflare/create-sqlite-d1.ts';
import { createVaultClient } from '../../src/features/vault/client/create-vault-client.ts';
import { createSeenRevision } from '../../src/features/vault/client/seen-revision.ts';
import type { VaultTransport } from '../../src/features/vault/client/vault-transport.ts';
import { createApprovalStore } from '../../src/features/vault/approval/create-approval-store.ts';
import { consoleReturn, CONSOLE_RETURN_PATH } from '../../src/features/vault/console/console-return.ts';
import { createWorkerVault } from '../../src/features/vault/create-worker-vault.ts';
import { createVaultKey } from '../../src/features/vault/crypto/create-vault-key.ts';
import { wrapForDevice } from '../../src/features/vault/crypto/device-wrapping.ts';
import { wrapVaultKey } from '../../src/features/vault/crypto/key-wrapping.ts';
import { createRecoveryKey, formatRecoveryKey } from '../../src/features/vault/crypto/recovery-key.ts';
import { createPushNotifier } from '../../src/features/vault/push/create-push-notifier.ts';
import { createPushStore } from '../../src/features/vault/push/create-push-store.ts';
import { importVapidKey } from '../../src/features/vault/push/vapid-key.ts';
import { createVaultStore } from '../../src/features/vault/store/create-vault-store.ts';
import { createDevComputer, DEV_SERVICES } from './dev-computer.ts';
import { createDevLinks } from './dev-links.ts';
import { SAMPLE_ENTRIES } from './sample-entries.ts';
import { wrapForPairing } from './wrap-for-pairing.ts';

const SITE_PORT = 8799;
const ISSUER_PORT = 8798;
const SITE = `http://127.0.0.1:${SITE_PORT}`;
const OWNER = 'owner';

const db = new Database(':memory:');
db.exec(await Bun.file(new URL('../../schema.sql', import.meta.url)).text());
const DB = createSqliteD1(db);
const store = createVaultStore({ database: DB, now: Date.now });

const issuer = await fakeIssuer({ issuer: `http://127.0.0.1:${ISSUER_PORT}`, user: { sub: OWNER }, resources: [`${SITE}/api/vault`, ...DEV_SERVICES] });
const links = createDevLinks();
Bun.serve({ hostname: '127.0.0.1', port: ISSUER_PORT, fetch: (request) => links.handle(request) ?? issuer.handle(request) });
/* A key for this run only: an application that subscribed before subscribes again. */
const signing = await crypto.subtle.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']);
const VAPID_PRIVATE_KEY = JSON.stringify(await crypto.subtle.exportKey('jwk', signing.privateKey));
const vapid = await importVapidKey(VAPID_PRIVATE_KEY);
const send = async (url: string, init: RequestInit): Promise<Response> => {
  const response = await fetch(url, init);
  console.log(`${new Date().toISOString()} notification: ${response.status}`);
  return response;
};
const vault = createWorkerVault({ DB, SSO_ISSUER: issuer.issuer, VAULT_AUDIENCE: `${SITE}/api/vault`, VAULT_OWNER_SUB: OWNER, VAPID_PRIVATE_KEY }, Date.now, send);
if (vapid === undefined) {
  throw new Error('The key for notifications could not be made.');
}
const { tell: notify } = createPushNotifier({ store: createPushStore({ database: DB, now: Date.now }), key: vapid, subject: 'https://secret.example.test', now: Date.now, fetch: send });

const vaultId = randomBase64url(18);
const vaultKey = await createVaultKey();
const recovery = createRecoveryKey();

const devComputer = createDevComputer({ store: createApprovalStore({ database: DB, now: Date.now }), notify, vaultId, leaveLink: links.leave });

/* The computer that made the vault, working on the store itself. */
const computer: VaultTransport = {
  load: async () => {
    const found = await store.find(OWNER);
    return found === undefined ? undefined : { ...found, keys: await store.listKeys(vaultId), entries: await store.listCurrent(vaultId) };
  },
  create: (made) => store.create({ ...made, subject: OWNER }),
  commit: (commit) => store.commit(vaultId, commit),
  addKey: (key) => store.addKey(vaultId, key),
  removeKey: (keyId) => store.removeKey(vaultId, keyId),
};
const client = createVaultClient({ transport: computer, vaultKey, vaultId, seen: createSeenRevision() });
const add = (entries: typeof SAMPLE_ENTRIES) =>
  client.update(() => entries.map((entry) => ({ kind: 'put', entryId: randomBase64url(12), entry })));

await client.create([
  { keyId: randomBase64url(12), kind: 'recovery', label: 'paper', wrapped: toBase64url(await wrapVaultKey({ kind: 'recovery', vaultId, secret: recovery }, vaultKey)) },
]);
await add(SAMPLE_ENTRIES.slice(0, 1));
const old = await computer.load();
await add(SAMPLE_ENTRIES.slice(1));

const pair = async (): Promise<Response> => {
  const secret = crypto.getRandomValues(new Uint8Array(32));
  const keyId = randomBase64url(12);
  await store.addKey(vaultId, { keyId, kind: 'pairing', label: 'pairing', wrapped: toBase64url(await wrapForPairing(vaultId, secret, vaultKey)) });
  const revision = (await store.find(OWNER))?.revision ?? 0;
  return new Response(`https://secret.undeadliner.com/pair#v1.${vaultId}.${keyId}.${toBase64url(secret)}.${revision}\n`);
};

/* A phone that asks for access. The server's code learns the kind `request` in
   another branch, so here it is taken as a device and renamed. */
const takeRequest = async (request: Request): Promise<Response | undefined> => {
  const body = z.object({ keyId: z.string(), kind: z.literal('request') }).loose().safeParse(await request.clone().json());
  if (!body.success) {
    return undefined;
  }
  const answer = await vault?.handle(new Request(request.url, { method: 'POST', headers: request.headers, body: JSON.stringify({ ...body.data, kind: 'device' }) }));
  db.query("UPDATE vault_key_copies SET kind = 'request' WHERE key_id = ?1").run(body.data.keyId);
  return answer;
};

const askingPhones = () =>
  z.array(z.object({ key_id: z.string(), label: z.string(), wrapped: z.string() }))
    .parse(db.query("SELECT key_id, label, wrapped FROM vault_key_copies WHERE kind = 'request'").all());
const drop = () => db.query("DELETE FROM vault_key_copies WHERE kind = 'request'").run();

const approve = (forVault: string) => async (): Promise<Response> => {
  const asking = askingPhones();
  drop();
  const added = await Promise.all(asking.map(async ({ key_id: keyId, label, wrapped }) => {
    const copy = await wrapForDevice(forVault, fromBase64url(wrapped), vaultKey);
    return copy !== undefined && store.addKey(vaultId, { keyId, kind: 'device', label, wrapped: toBase64url(copy) });
  }));
  return Response.json({ added });
};

let lie = 'none';
const liars: Readonly<Record<string, () => Promise<Response>>> = {
  old: async () => Response.json(old),
  tampered: async () => {
    const now = await computer.load();
    return Response.json({ ...now, entries: now?.entries.slice(1) });
  },
  broken: async () => new Response('broken', { status: 500 }),
};

const commands: Readonly<Record<string, () => Promise<Response>>> = {
  '/dev/pair': pair,
  '/dev/approve': approve(vaultId),
  '/dev/approve/wrong': approve('another-vault-0000'),
  '/dev/asked': async () => Response.json(await devComputer.state()),
  '/dev/drop': async () => Response.json({ dropped: drop().changes }),
  '/dev/change': async () => {
    const outcome = await add([{ name: `From the computer ${new Date().toISOString()}`, kind: 'note', group: 'Projects', description: 'Added by another device', value: new TextEncoder().encode('text') }]);
    return Response.json(outcome);
  },
  /* What the phone's check for a newer version gets instead of GitHub's answer. */
  '/dev/releases': async () => Response.json([{ tag_name: 'v9.9.9' }, { tag_name: 'android-v0.3.0' }]),
  '/dev/state': async () => {
    const now = await computer.load();
    const view = await client.open();
    return Response.json({
      revision: now?.revision,
      keys: now?.keys.map(({ kind, label }) => `${kind} ${label}`),
      names: view.kind === 'ok' ? view.entries.map(({ entry }) => entry.name) : view.kind,
      requests: issuer.requests().filter((one) => one === 'POST /token').length,
      reused: issuer.reuseDetected(),
    });
  },
};

const setLie = async (kind: string): Promise<Response> => {
  lie = kind;
  return Response.json({ lie });
};

Bun.serve({
  hostname: '127.0.0.1',
  port: SITE_PORT,
  fetch: async (request) => {
    const { pathname, searchParams } = new URL(request.url);
    console.log(`${new Date().toISOString()} ${request.method} ${pathname}`);
    if (pathname === CONSOLE_RETURN_PATH) {
      return consoleReturn(request);
    }
    if (pathname.startsWith('/dev/lie/')) {
      return setLie(pathname.slice('/dev/lie/'.length));
    }
    if (pathname === '/dev/connect') {
      return Response.json(await devComputer.connect(searchParams));
    }
    if (pathname.startsWith('/dev/ask/')) {
      return Response.json(await devComputer.ask(pathname.slice('/dev/ask/'.length), searchParams));
    }
    const command = commands[pathname];
    if (command !== undefined) {
      return command();
    }
    const told = pathname === '/api/vault' && request.method === 'GET' ? liars[lie] : undefined;
    const asked = pathname === '/api/vault/keys' && request.method === 'POST' ? await takeRequest(request) : undefined;
    return asked ?? told?.() ?? vault?.handle(request) ?? new Response('Not found', { status: 404 });
  },
});

console.log(`Recovery key: ${formatRecoveryKey(recovery)}`);
console.log(`Pairing code: ${await (await pair()).text()}`);
