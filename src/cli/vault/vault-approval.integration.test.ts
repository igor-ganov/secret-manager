import { afterEach, describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { mkdtemp, readdir, rm, stat } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { serveFakeIssuer } from '@igor-ganov/sso-client/testing';
import { createAppRequestHandler } from '../../features/app/create-app-request-handler.ts';
import { createSqliteD1 } from '../../features/cloudflare/create-sqlite-d1.ts';
import { randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { OPEN_MS } from '../../features/vault/approval/approval-messages.ts';
import { ANSWER_MS } from '../../features/vault/approval/create-approval-store.ts';
import { createWorkerVault } from '../../features/vault/create-worker-vault.ts';
import { createVaultKey } from '../../features/vault/crypto/create-vault-key.ts';
import { parseConnectLink } from '../../features/vault/crypto/connect-link.ts';
import { createDeviceKeyPair, exportDevicePublicKey, wrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import { wrapLinkKey } from '../../features/vault/crypto/link-wrapping.ts';
import { QUIET_MS } from '../../features/vault/push/create-push-store.ts';
import { saveDevice, savePendingDevice } from './console-device.ts';
import { createVaultSession } from './create-vault-session.ts';
import { createMemoryKeychain, type Keychain } from './keychain.ts';
import { localFileAccess } from './local-file-access.ts';
import { makeDevice } from './make-device.ts';
import { runVault } from './run-vault.ts';
import { createScriptedPhone } from './scripted-phone.ts';

/* The real console against the real Worker code over HTTP on this computer. Not
   real: the SSO, the phone, and the system's password store. */

const bytes = (text: string) => new TextEncoder().encode(text);
const MAIL = { name: 'mail', kind: 'password', group: 'home', description: 'opens the mailbox', login: 'me', value: bytes('hunter2') } as const;
const KEY = { name: '../deploy key', kind: 'file', group: 'work', description: 'signs releases', value: Uint8Array.from([0, 255, 10]) } as const;
const WHY = ['--why', 'to test the release', '--as', 'assistant'] as const;

const cleaning: (() => Promise<unknown>)[] = [];
afterEach(async () => {
  await Promise.all(cleaning.splice(0).map((clean) => clean()));
});

const signingKey = async (): Promise<string> => {
  const pair = await crypto.subtle.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']);
  return JSON.stringify(await crypto.subtle.exportKey('jwk', pair.privateKey));
};

const build = async () => {
  const folder = await mkdtemp(join(tmpdir(), 'vault-approval-'));
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  const clock = { ahead: 0 };
  const pushed: RequestInit[] = [];
  const handler: { serve: (request: Request) => Promise<Response> } = { serve: async () => new Response(undefined, { status: 503 }) };
  const web = Bun.serve({ hostname: '127.0.0.1', port: 0, fetch: (request) => handler.serve(request) });
  const site = `http://127.0.0.1:${web.port}`;
  const { issuer, stop } = await serveFakeIssuer({ port: 0, user: { sub: 'owner' }, resources: [`${site}/api/vault`] });
  const vault = createWorkerVault(
    { DB: createSqliteD1(db), SSO_ISSUER: issuer.issuer, VAULT_AUDIENCE: `${site}/api/vault`, VAULT_OWNER_SUB: 'owner', VAPID_PRIVATE_KEY: await signingKey() },
    () => Date.now() + clock.ahead,
    async (_url, init) => { pushed.push(init); return new Response(undefined, { status: 201 }); },
  );
  const app = createAppRequestHandler({ api: async () => new Response(), links: async () => new Response(), vault: vault?.handle });
  handler.serve = (request) => app(request);
  cleaning.push(() => web.stop(true), stop, () => rm(folder, { recursive: true, force: true }));

  const openBrowser = async (url: string): Promise<boolean> => (await fetch(issuer.authorize(url))).ok;

  const phoneSession = createVaultSession({ issuer: issuer.issuer, site, keychain: createMemoryKeychain(), openBrowser, showLink: () => undefined });
  await phoneSession.signIn();
  const phone = await createScriptedPhone({ url: `${site}/api/vault`, accessToken: async () => (await phoneSession.accessToken()) ?? '' });
  await phone.createVault();
  await phone.put(MAIL);
  await phone.put(KEY);

  /* `meanwhile`: what happens each time the console pauses. A console nobody helps would wait for ever. */
  const computer = async (deviceLabel = 'Console on laptop', keychain: Keychain = createMemoryKeychain()) => {
    const out: string[] = [];
    const err: string[] = [];
    const state = { terminal: false, stdin: 'from stdin\n' };
    const run = async (words: readonly string[], meanwhile: () => Promise<unknown> = () => Promise.reject(new Error('nobody answers'))): Promise<number> => {
      out.length = 0;
      err.length = 0;
      let pauses = 0;
      return runVault(
        {
          ...localFileAccess, issuer: issuer.issuer, site, keychain, openBrowser, deviceLabel, stdoutIsTerminal: state.terminal, now: () => Date.now() + clock.ahead,
          resolvePath: (path) => join(folder, path),
          print: (text) => void out.push(text), printError: (text) => void err.push(text),
          writeOut: async (value) => void out.push(new TextDecoder().decode(value)),
          ask: async () => undefined, askHidden: async () => undefined, readStdin: async () => bytes(state.stdin),
          wait: async () => {
            pauses += 1;
            if (pauses > 20) {
              throw new Error('waited too long');
            }
            await meanwhile();
          },
        },
        words,
      );
    };
    expect(await run(['login'])).toBe(0);
    return { out, err, state, keychain, run };
  };

  type Computer = { readonly out: readonly string[] };
  /* The link the computer shows. Here the site is not on https, as the phone wants it. */
  const linkOf = ({ out }: Computer): string => (out.find((line) => line.includes('#v1.')) ?? '').replace(site, 'https://secret.test');
  const confirming = (one: Computer) => () => phone.confirm(linkOf(one));

  const connected = async (label = 'Console on laptop') => {
    const one = await computer(label);
    expect(await one.run(['connect'], confirming(one))).toBe(0);
    return one;
  };

  const everythingStored = () =>
    JSON.stringify(['vaults', 'vault_key_copies', 'vault_entries', 'vault_clients', 'vault_asks', 'vault_push'].map((table) => db.query(`SELECT * FROM ${table}`).all()));

  return { folder, db, site, clock, pushed, handler, issuer, phone, computer, linkOf, confirming, connected, everythingStored };
};

const modeOf = async (path: string): Promise<number> => (await stat(path)).mode & 0o777;

describe('connecting a computer (AP-1)', () => {
  test('its link and one confirmation on the phone', async () => {
    const { phone, computer, confirming, linkOf, site } = await build();
    const mine = await computer();
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
    expect(mine.out[0]).toStartWith(`${site}/connect#v1.`);
    expect(parseConnectLink(linkOf(mine))?.clientId).toBe((await phone.computers())[0]?.clientId ?? '');
    expect((await phone.computers())[0]).toMatchObject({ label: 'Console on laptop' });
    expect(await mine.run(['connect'])).toBe(0);
    expect(mine.out).toEqual(['This computer is connected already.']);
    expect(await phone.computers()).toHaveLength(1);
  });

  test('a terminal shows the link as a QR code too', async () => {
    const { computer, linkOf } = await build();
    const mine = await computer();
    mine.state.terminal = true;
    expect(await mine.run(['connect', '--no-wait'])).toBe(4);
    expect(mine.out).toHaveLength(2);
    expect(mine.out[0]).toContain('\u2588');
    expect(parseConnectLink(linkOf(mine))).toBeDefined();
  });

  test('nothing in the password store opens the vault; the private key and the secret of the link are gone', async () => {
    const { computer, site, confirming, linkOf, phone, everythingStored } = await build();
    const kept = new Map<string, string>();
    const memory = createMemoryKeychain();
    const keychain: Keychain = { ...memory, set: async (name, value) => { kept.set(name, value); await memory.set(name, value); }, remove: async (name) => { kept.delete(name); await memory.remove(name); } };
    const mine = await computer('laptop', keychain);
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
    expect([...kept.keys()].sort()).toEqual([`link ${site}`, `sso ${site}`]);
    const secret = linkOf(mine).split('.').at(-1) ?? '';
    expect(secret).toHaveLength(43);
    for (const text of [toBase64url(phone.rawKey), secret]) {
      expect([...kept.values()].join()).not.toContain(text);
    }
    expect(everythingStored()).not.toContain(secret);
  });

  test('a connection survives the end of the program, before and after the answer', async () => {
    const { phone, computer, confirming, linkOf } = await build();
    const mine = await computer();
    expect(await mine.run(['connect', '--no-wait'])).toBe(4);
    const link = linkOf(mine);
    expect(await mine.run(['connect', '--no-wait'])).toBe(4);
    expect(linkOf(mine)).toBe(link);
    expect(await phone.waitingComputers()).toHaveLength(1);
    expect(await confirming(mine)()).toBe('connected');
    expect(await mine.run(['connect', '--no-wait'])).toBe(0);
  });

  test('refused on the phone: said once, then a new request may be made', async () => {
    const { phone, computer, confirming } = await build();
    const mine = await computer();
    const refuse = async () => {
      const [first] = await phone.waitingComputers();
      await phone.disconnect(first?.clientId ?? '');
    };
    expect(await mine.run(['connect'], refuse)).toBe(3);
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
  });

  test('somebody with the sign-in puts in a link of their own: it is refused, said, and nothing is kept', async () => {
    const { phone, computer, confirming, site } = await build();
    const mine = await computer();
    const forge = (withSecret: boolean) => async () => {
      const [{ clientId, publicKey } = { clientId: '', publicKey: '' }] = await phone.waitingComputers();
      const point = new Uint8Array(Buffer.from(publicKey, 'base64url'));
      const theirs = await createVaultKey();
      const wrapped = withSecret
        ? await wrapLinkKey({ vaultId: phone.vaultId, clientId, connectSecret: crypto.getRandomValues(new Uint8Array(32)) }, point, theirs)
        : await wrapForDevice(phone.vaultId, point, theirs);
      await phone.call('PUT', `/clients/${clientId}/link`, [204], { wrapped: toBase64url(wrapped ?? new Uint8Array()) });
    };
    for (const forged of [forge(false), forge(true)]) {
      expect(await mine.run(['connect'], forged)).toBe(1);
      expect(mine.err.join()).toContain('somebody else tried');
      expect([await mine.keychain.get(`link ${site}`), await mine.keychain.get(`new link ${site}`)]).toEqual([undefined, undefined]);
      expect(await phone.computers()).toEqual([]);
    }
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
  });

  test('a server that swaps the public key or the name is refused on the phone', async () => {
    const { phone, computer, confirming, db } = await build();
    const mine = await computer();
    await mine.run(['connect', '--no-wait']);
    const [before] = await phone.waitingComputers();
    const theirs = toBase64url(await exportDevicePublicKey(await createDeviceKeyPair()));
    db.query('UPDATE vault_clients SET public_key = ?1').run(theirs);
    expect(await confirming(mine)()).toBe('refused');
    db.query("UPDATE vault_clients SET public_key = ?1, label = 'Family laptop'").run(before?.publicKey ?? '');
    expect(await confirming(mine)()).toBe('refused');
    db.query('UPDATE vault_clients SET label = ?1').run(before?.label ?? '');
    expect(await confirming(mine)()).toBe('connected');
  });

  test('a proof that is used again fits no other computer', async () => {
    const { phone, computer, linkOf } = await build();
    const mine = await computer();
    await mine.run(['connect', '--no-wait']);
    const [{ clientId, label, publicKey, proof } = { clientId: '', label: '', publicKey: '', proof: '' }] = await phone.waitingComputers();
    const theirs = toBase64url(await exportDevicePublicKey(await createDeviceKeyPair()));
    await phone.call('POST', '/clients', [201], { clientId: 'copy', label, publicKey, proof });
    await phone.call('POST', '/clients', [201], { clientId: 'theirs', label, publicKey: theirs, proof });
    for (const other of ['copy', 'theirs']) {
      expect(await phone.confirm(linkOf(mine).replace(clientId, other))).toBe('refused');
    }
    expect((await phone.waitingComputers()).map((one) => one.clientId)).toContain(clientId);
  });

  test('the secret of a link works once', async () => {
    const { phone, computer, linkOf, db, site } = await build();
    const mine = await computer();
    await mine.run(['connect', '--no-wait']);
    const link = linkOf(mine);
    expect(await phone.confirm(link)).toBe('connected');
    expect(await phone.confirm(link)).toBe('gone');
    expect(await mine.run(['connect'])).toBe(0);
    const kept = await mine.keychain.get(`link ${site}`);
    /* A server that lets the computer wait again: the phone answers, and the computer does not listen. */
    db.query("UPDATE vault_clients SET connected_at = 0, wrapped_link = ''").run();
    expect(await phone.confirm(link)).toBe('connected');
    expect(await mine.run(['connect'])).toBe(0);
    expect(await mine.keychain.get(`link ${site}`)).toBe(kept ?? '');
    expect(await mine.keychain.get(`new link ${site}`)).toBeUndefined();
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'x'], () => phone.grant())).toBe(0);
  });

  test('--cancel drops the connection on both sides, and says when the server could not be told', async () => {
    const { phone, computer, confirming, linkOf, handler, site } = await build();
    const mine = await computer();
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    await mine.run(['connect', '--no-wait']);
    const old = linkOf(mine);
    expect(mine.err.join()).toContain('browser');
    const { serve } = handler;
    handler.serve = async () => new Response(undefined, { status: 502 });
    expect(await mine.run(['connect', '--cancel'], async () => undefined).catch(() => 'failed')).not.toBe(0);
    expect(await mine.keychain.get(`new link ${site}`)).toBeDefined();
    handler.serve = serve;
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    expect(await phone.confirm(old)).toBe('gone');
    expect(await mine.keychain.get(`new link ${site}`)).toBeUndefined();
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
    expect(linkOf(mine)).not.toBe(old);
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    expect(await phone.computers()).toHaveLength(1);
    expect(await mine.run(['connect', '--cancel', '--no-wait'])).toBe(64);
  });

  test('a link ends after a day, also when the server keeps the computer waiting', async () => {
    const { phone, computer, linkOf, confirming, clock, db } = await build();
    const mine = await computer();
    await mine.run(['connect', '--no-wait']);
    const old = linkOf(mine);
    const keepWaiting = async () => {
      clock.ahead += OPEN_MS;
      db.query('UPDATE vault_clients SET created_at = ?1').run(Date.now() + clock.ahead);
    };
    expect(await mine.run(['connect'], keepWaiting)).toBe(3);
    await mine.run(['connect', '--no-wait']);
    const second = linkOf(mine);
    expect(second).not.toBe(old);
    await keepWaiting();
    expect(await phone.confirm(second)).toBe('connected');
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
    expect(linkOf(mine)).not.toBe(second);
    expect(await phone.computers()).toHaveLength(1);
  });

  test('a name that is in use is refused; one with hidden characters is cleaned', async () => {
    const { phone, computer, connected, confirming } = await build();
    await connected('Laptop');
    const other = await computer('laptop');
    expect(await other.run(['connect'])).toBe(1);
    expect(other.err.join()).toContain('this name');
    const odd = await computer(` lap\u200btop\n\u202e 2${'x'.repeat(200)}`);
    expect(await odd.run(['connect'], confirming(odd))).toBe(0);
    expect((await phone.computers()).some(({ label }) => label.startsWith('lap top 2xxx') && label.length <= 100)).toBe(true);
  });

  test('without a connection there is nothing to ask with; disconnected on the phone it is said', async () => {
    const { phone, computer, connected, confirming } = await build();
    expect(await (await computer()).run(['ask', 'mail', ...WHY, '--out', 'x'])).toBe(2);
    const mine = await connected('second');
    const id = (await phone.computers()).find(({ label }) => label === 'second')?.clientId ?? '';
    await phone.disconnect(id);
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'x'])).toBe(2);
    expect(mine.err.join()).toContain('disconnected');
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'x'], phone.grant)).toBe(0);
  });
});

describe('asking (AP-2, AP-4)', () => {
  test('several entries with one confirmation, each in a file only its owner reads', async () => {
    const { phone, connected, folder } = await build();
    const mine = await connected();
    const seen: unknown[] = [];
    const code = await mine.run(['ask', 'mail', '../deploy key', ...WHY, '--out', 'got/here'], async () => void seen.push(...(await phone.grant())));
    expect(code).toBe(0);
    expect(seen).toEqual([{ action: 'read', names: ['mail', '../deploy key'], program: 'assistant', reason: 'to test the release', askedAt: expect.any(Number) }]);
    const files = (await readdir(join(folder, 'got/here'))).sort();
    expect(files).toEqual(['__deploy key', 'mail']);
    expect(await Bun.file(join(folder, 'got/here/mail')).text()).toBe('hunter2');
    expect(await Bun.file(join(folder, 'got/here', files.find((name) => name !== 'mail') ?? '')).bytes()).toEqual(KEY.value);
    expect(await modeOf(join(folder, 'got/here/mail'))).toBe(0o600);
    expect(await modeOf(join(folder, 'got/here'))).toBe(0o700);
    expect([...mine.out, ...mine.err].join()).not.toContain('hunter2');
    expect(mine.out[0]).toBe(['granted', 'mail', 'mail', 'me', join(folder, 'got/here/mail')].join('\t'));
    expect(await phone.openRequests()).toEqual([]);
  });

  test('refused, and granted only in part, are told apart', async () => {
    const { phone, connected, folder } = await build();
    const mine = await connected();
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'a'], phone.refuse)).toBe(3);
    expect(await mine.run(['ask', 'mail', 'gone', ...WHY, '--out', 'b'], () => phone.grant())).toBe(5);
    expect(mine.out.map((line) => line.split('\t').slice(0, 2))).toEqual([['granted', 'mail'], ['refused', 'gone']]);
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'c'], () => phone.grant(() => false))).toBe(3);
    expect(await readdir(join(folder, 'a'))).toEqual([]);
  });

  test('--no-wait: another run collects the answer, once', async () => {
    const { phone, connected, folder } = await build();
    const mine = await connected();
    expect(await mine.run(['ask', 'mail', ...WHY, '--no-wait', '--out', 'later'])).toBe(4);
    const [id = ''] = mine.out;
    expect(await mine.run(['answer', id, '--no-wait'])).toBe(4);
    expect(await mine.run(['answer'])).toBe(0);
    expect(mine.out.map((line) => line.split('\t').slice(0, 3))).toEqual([[id, 'read', 'waiting']]);
    await phone.grant();
    expect(await mine.run(['answer', id])).toBe(0);
    expect(await Bun.file(join(folder, 'later/mail')).text()).toBe('hunter2');
    expect(await mine.run(['answer', id])).toBe(1);
    expect(await mine.run(['answer'])).toBe(0);
    expect(mine.out).toEqual([]);
  });

  test('a run that was killed while waiting loses nothing', async () => {
    const { phone, connected, folder } = await build();
    const mine = await connected();
    /* The pause that never ends stands for the killed program. */
    const killed = Promise.withResolvers<void>();
    void mine.run(['ask', 'mail', ...WHY, '--out', 'kept'], () => { killed.resolve(); return new Promise(() => undefined); });
    await killed.promise;
    await phone.grant();
    expect(await mine.run(['answer'])).toBe(0);
    const [id = ''] = (mine.out[0] ?? '').split('\t');
    expect(await mine.run(['answer', id])).toBe(0);
    expect(await Bun.file(join(folder, 'kept/mail')).text()).toBe('hunter2');
  });

  test('files that are there already: one of an earlier run is taken as written, another one is left alone', async () => {
    const { phone, connected, folder } = await build();
    const mine = await connected();
    await Bun.write(join(folder, 'x/mail'), 'hunter2');
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'x'], () => phone.grant())).toBe(0);
    expect(await readdir(join(folder, 'x'))).toEqual(['mail']);
    await Bun.write(join(folder, 'y/mail'), 'mine');
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'y'], () => phone.grant())).toBe(0);
    expect(await Bun.file(join(folder, 'y/mail')).text()).toBe('mine');
    expect(await Bun.file(join(folder, 'y/mail (2)')).text()).toBe('hunter2');
  });

  test('a value that finds no place stays on the server until it does', async () => {
    const { phone, connected, folder } = await build();
    const mine = await connected();
    await mine.run(['get', 'mail', ...WHY, '--no-wait', '--out', 'one']);
    const [id = ''] = mine.out;
    await phone.grant();
    await Bun.write(join(folder, 'one'), 'mine');
    expect(await mine.run(['answer', id])).toBe(1);
    expect(await mine.run(['answer', id, '--out', 'two'])).toBe(0);
    expect(await Bun.file(join(folder, 'one')).text()).toBe('mine');
    expect(await Bun.file(join(folder, 'two')).text()).toBe('hunter2');
  });

  test('an ask whose confirmation got lost is not sent twice', async () => {
    const { phone, connected, handler } = await build();
    const mine = await connected();
    const { serve } = handler;
    handler.serve = async (request) => {
      const lost = request.method === 'POST' && request.url.endsWith('/asks');
      const answer = await serve(request);
      handler.serve = lost ? serve : handler.serve;
      return lost ? new Response(undefined, { status: 502 }) : answer;
    };
    const seen: unknown[] = [];
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'x'], async () => void seen.push(...(await phone.grant())))).toBe(0);
    expect(seen).toHaveLength(1);
  });

  test('a sign-in that ended while waiting is said; the request can be collected after the next one', async () => {
    const { phone, connected, handler } = await build();
    const mine = await connected();
    const { serve } = handler;
    handler.serve = (request) => (request.method === 'GET' ? Promise.resolve(new Response(undefined, { status: 401 })) : serve(request));
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'x'], async () => undefined)).toBe(2);
    expect(mine.err.join()).toContain('secret vault login');
    handler.serve = serve;
    await phone.grant();
    await mine.run(['answer']);
    expect(await mine.run(['answer', (mine.out[0] ?? '').split('\t')[0] ?? ''])).toBe(0);
  });

  test('a server that is away for a while does not end the waiting', async () => {
    const { phone, connected, handler } = await build();
    const mine = await connected();
    const { serve } = handler;
    let pauses = 0;
    const meanwhile = async () => {
      pauses += 1;
      handler.serve = pauses < 3 ? async () => new Response('broken', { status: 502 }) : serve;
      if (pauses === 4) {
        await phone.grant();
      }
    };
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'x'], meanwhile)).toBe(0);
    expect(pauses).toBeGreaterThanOrEqual(4);
  });

  test('without a reason or a place for the values nobody is asked (AP-2.1, AP-2.5)', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    for (const words of [['ask', 'mail', '--out', 'x'], ['ask', 'mail', '--why', ' ', '--out', 'x'], ['ask', 'mail', ...WHY], ['ask', 'mail', 'b', ...WHY, '--stdout'], ['ask', ...WHY], ['ask', 'mail', '--list', ...WHY], ['get', 'mail', ...WHY], ['get', 'mail', '--stdout'], ['list'], ['save', 'x', '--stdin']]) {
      expect([words, await mine.run(words)]).toEqual([words, 64]);
    }
    for (const words of [['ask', 'n'.repeat(201), ...WHY], ['save', 'n'.repeat(201), '--stdin', ...WHY], ['ask', 'mail', '--why', 'r'.repeat(501)], ['ask', 'mail', '--why', 'r', '--as', 'p'.repeat(101)], ['ask', ...Array.from({ length: 51 }, (_, index) => `n${index}`), ...WHY]]) {
      expect(await mine.run([...words, '--no-wait'])).toBe(64);
    }
    expect(await phone.openRequests()).toEqual([]);
  });

  test('get, list and set are requests too', async () => {
    const { phone, connected, folder } = await build();
    const mine = await connected();
    expect(await mine.run(['get', 'mail', ...WHY, '--stdout'], () => phone.grant())).toBe(0);
    expect(mine.out).toEqual(['hunter2']);
    expect(await mine.run(['get', 'mail', ...WHY, '--out', 'one.txt'], () => phone.grant())).toBe(0);
    expect(await Bun.file(join(folder, 'one.txt')).text()).toBe('hunter2');
    expect(await mine.run(['get', 'mail', ...WHY, '--out', 'one.txt'])).toBe(1);
    expect(await mine.run(['list', ...WHY, '--group', 'home'], () => phone.grant())).toBe(0);
    expect(mine.out).toEqual(['home\tmail\tpassword\t\topens the mailbox']);
    expect(await mine.run(['ask', '--list', ...WHY], () => phone.grant())).toBe(0);
    expect(mine.out).toHaveLength(2);
    expect(await mine.run(['set', 'mail', '--stdin', ...WHY], () => phone.grant())).toBe(0);
    expect((await phone.entries()).find(({ name }) => name === 'mail')).toMatchObject({ value: bytes('from stdin'), description: 'opens the mailbox', group: 'home' });
  });

  test('a value meant for the terminal is not printed by a later run without one (V-4.3)', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    mine.state.terminal = true;
    expect(await mine.run(['get', 'mail', ...WHY, '--no-wait'])).toBe(4);
    const [id = ''] = mine.out;
    await phone.grant();
    mine.state.terminal = false;
    expect(await mine.run(['answer', id])).toBe(64);
    expect(mine.out).toEqual([]);
    expect(await mine.run(['answer', id, '--stdout'])).toBe(0);
    expect(mine.out).toEqual(['hunter2']);
  });

  test('a new entry reaches the vault', async () => {
    const { phone, connected, everythingStored } = await build();
    const mine = await connected();
    expect(await mine.run(['save', 'token', '--stdin', '--about', 'for the pipeline', '--group', 'work', ...WHY], () => phone.grant())).toBe(0);
    expect(mine.out).toEqual(['saved\ttoken']);
    expect((await phone.entries()).find(({ name }) => name === 'token')).toEqual({ name: 'token', kind: 'password', description: 'for the pipeline', group: 'work', value: bytes('from stdin') });
    expect(everythingStored()).not.toContain('from stdin');
  });

  test('one taken back cannot be answered', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    await mine.run(['ask', 'mail', ...WHY, '--no-wait']);
    const [id = ''] = mine.out;
    const [open] = await phone.openRequests();
    expect(await mine.run(['withdraw', id])).toBe(0);
    expect(await phone.openRequests()).toEqual([]);
    expect(open && (await phone.send(id, await phone.sealFor(open, { kind: 'refused' })))).toBe(409);
    expect(await mine.run(['withdraw', id])).toBe(1);
  });
});

describe('what goes wrong', () => {
  test('nobody answers for a day, or nobody collects for 10 minutes', async () => {
    const { phone, connected, clock } = await build();
    const mine = await connected();
    const expire = (ms: number) => async () => { clock.ahead += ms; };
    expect(await mine.run(['ask', 'mail', ...WHY, '--out', 'x'], expire(OPEN_MS))).toBe(6);
    await mine.run(['ask', 'mail', ...WHY, '--no-wait', '--out', 'x']);
    const [id = ''] = mine.out;
    await phone.grant();
    clock.ahead += ANSWER_MS;
    expect(await mine.run(['answer', id])).toBe(6);
  });

  test('a second answer is refused, and the first one stays', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    await mine.run(['ask', 'mail', ...WHY, '--no-wait', '--out', 'x']);
    const [id = ''] = mine.out;
    const [open] = await phone.openRequests();
    if (open === undefined) {
      throw new Error('one open request expected');
    }
    expect(await phone.send(id, await phone.sealFor(open, { kind: 'refused' }))).toBe(204);
    await phone.grant();
    expect(await phone.send(id, await phone.sealFor(open, { kind: 'read', items: [{ asked: 'mail', entry: MAIL }] }))).toBe(409);
    expect(await mine.run(['answer', id])).toBe(3);
  });

  test('another connected computer cannot open the answer (AP-4.1)', async () => {
    const { phone, connected, site } = await build();
    const [mine, other] = [await connected('one'), await connected('two')];
    await mine.run(['ask', 'mail', ...WHY, '--no-wait', '--out', 'x']);
    const [id = ''] = mine.out;
    await phone.grant();
    /* Even with everything the first one remembers about the request. */
    await other.keychain.set(`ask ${site} ${id}`, (await mine.keychain.get(`ask ${site} ${id}`)) ?? '');
    expect(await other.run(['answer', id])).toBe(1);
    expect(other.out).toEqual([]);
    expect(await mine.run(['answer', id])).toBe(0);
  });

  test('a server cannot use an old answer, or an ask, for another request', async () => {
    const { phone, connected, db } = await build();
    const mine = await connected();
    await mine.run(['ask', 'mail', ...WHY, '--no-wait', '--out', 'x']);
    const [first = ''] = mine.out;
    await mine.run(['ask', '../deploy key', ...WHY, '--no-wait', '--out', 'y']);
    const [second = ''] = mine.out;
    const copy = db.query<{ ask: string }, [string]>('SELECT ask FROM vault_asks WHERE request_id = ?1').get(first)?.ask ?? '';
    /* The owner is shown one request under the id of another: it does not open. */
    db.query('UPDATE vault_asks SET ask = ?1 WHERE request_id = ?2').run(copy, second);
    expect((await phone.openRequests()).filter(({ ask }) => ask === undefined).map(({ requestId }) => requestId)).toEqual([second]);
    await phone.grant();
    /* The answer to one request is handed out for the other. */
    db.query('UPDATE vault_asks SET answered_at = ?1, answer = (SELECT answer FROM vault_asks WHERE request_id = ?2) WHERE request_id = ?3').run(Date.now(), first, second);
    expect(await mine.run(['answer', second])).toBe(1);
    expect(mine.out).toEqual([]);
    expect(await mine.run(['answer', first])).toBe(0);
  });

  test('a repeated ask finds its id taken, also after the answer was collected', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    await mine.run(['ask', 'mail', ...WHY, '--no-wait', '--out', 'x']);
    const [open] = await phone.openRequests();
    await phone.grant();
    await mine.run(['answer', open?.requestId ?? '']);
    const { requestId = '', clientId = '', sealed = '' } = open ?? {};
    await expect(phone.call('POST', '/asks', [204], { requestId, clientId, ask: sealed })).rejects.toMatchObject({ status: 409 });
    expect(await phone.send(open?.requestId ?? '', 'eA')).toBe(409);
    expect(await phone.openRequests()).toEqual([]);
  });

  test('the server stores and sends nothing readable (AP-2.3, AP-3.1)', async () => {
    const { phone, connected, everythingStored, pushed, clock } = await build();
    const receiver = toBase64url(await exportDevicePublicKey(await createDeviceKeyPair()));
    await phone.call('PUT', '/push', [204], { pushId: 'p', endpoint: 'https://fcm.googleapis.com/fcm/send/x', p256dh: receiver, auth: randomBase64url(16) });
    const mine = await connected();
    clock.ahead += QUIET_MS;
    await mine.run(['ask', 'mail', '../deploy key', ...WHY, '--no-wait', '--out', 'x']);
    const before = everythingStored();
    await phone.grant();
    const stored = before + everythingStored();
    const encoded = (text: string) => [text, btoa(text).slice(0, 6)];
    for (const word of ['mail', 'deploy key', 'to test the release', 'assistant', 'hunter2'].flatMap(encoded)) {
      expect(stored).not.toContain(word);
    }
    expect(pushed).toHaveLength(2);
    const sizes = pushed.map(({ body }) => (body instanceof Uint8Array ? body.byteLength : 0));
    expect(sizes[0]).toBe(sizes[1] ?? 0);
    expect(sizes[0]).toBeLessThan(130);
  });
});

describe('a computer connected the old way (AP-5)', () => {
  const holding = async () => {
    const world = await build();
    const mine = await world.computer();
    const vaultKey = await crypto.subtle.importKey('raw', world.phone.rawKey, 'AES-GCM', true, ['encrypt', 'decrypt']);
    const made = await makeDevice(world.phone.vaultId, vaultKey, 'laptop');
    if (made === undefined) {
      throw new Error('no device');
    }
    await saveDevice(mine.keychain, world.site, made.device);
    world.db.query("INSERT INTO vault_key_copies (vault_id, key_id, kind, label, wrapped, created_at) VALUES (?1, ?2, 'device', 'laptop', ?3, 0)").run(world.phone.vaultId, made.row.keyId, made.row.wrapped);
    return { ...world, mine, keyId: made.row.keyId };
  };
  const NOTICE = 'give-up-key';

  test('works as before and says every time that it holds the key', async () => {
    const { mine } = await holding();
    expect(await mine.run(['get', 'mail', '--stdout'])).toBe(0);
    expect(mine.out).toEqual(['hunter2']);
    expect(mine.err.join()).toContain(NOTICE);
    for (const words of [['create'], ['recover'], ['pair'], ['approve']]) {
      expect([words, await mine.run(words)]).toEqual([words, 64]);
      expect(mine.err.join()).toContain('--holds-vault-key');
    }
  });

  test('gives the key up only after the new way works', async () => {
    const { mine, phone, db, site, keyId, confirming } = await holding();
    expect(await mine.run(['give-up-key', '--no-wait'])).toBe(4);
    expect(await mine.run(['get', 'mail', '--stdout'])).toBe(0);
    expect(await mine.run(['give-up-key'], confirming(mine))).toBe(0);
    expect(await mine.keychain.get(`device ${site}`)).toBeUndefined();
    expect(db.query<{ removed_at: number }, [string]>('SELECT removed_at FROM vault_key_copies WHERE key_id = ?1').get(keyId)?.removed_at).toBeGreaterThan(0);
    expect(await mine.run(['give-up-key'])).toBe(0);
    expect(mine.err.join()).not.toContain(NOTICE);
    expect(await mine.run(['get', 'mail', '--stdout'])).toBe(64);
    expect(await mine.run(['get', 'mail', '--stdout', ...WHY], () => phone.grant())).toBe(0);
    expect(await mine.run(['rm', 'mail'])).toBe(1);
    expect(await mine.run(['devices'])).toBe(0);
    expect(mine.out.map((line) => line.split('\t')[0]).sort()).toEqual(['computer', 'device', 'recovery']);
  });

  test('a key whose arrival at the server was not confirmed counts too', async () => {
    const { mine, phone, db, site, keyId, confirming } = await holding();
    const vaultKey = await crypto.subtle.importKey('raw', phone.rawKey, 'AES-GCM', true, ['encrypt', 'decrypt']);
    const second = await makeDevice(phone.vaultId, vaultKey, 'laptop');
    if (second === undefined) {
      throw new Error('no device');
    }
    await savePendingDevice(mine.keychain, site, second.device);
    db.query("INSERT INTO vault_key_copies (vault_id, key_id, kind, label, wrapped, created_at) VALUES (?1, ?2, 'device', 'laptop', ?3, 0)").run(phone.vaultId, second.row.keyId, second.row.wrapped);
    const left = () => db.query<{ key_id: string }, []>('SELECT key_id FROM vault_key_copies WHERE removed_at = 0').all().map(({ key_id }) => key_id);
    expect(left()).toEqual(expect.arrayContaining([keyId, second.row.keyId]));
    db.query("UPDATE vault_key_copies SET removed_at = 1 WHERE key_id = 'phone'").run();
    expect(await mine.run(['give-up-key'])).toBe(1);
    db.query("UPDATE vault_key_copies SET removed_at = 0 WHERE key_id = 'phone'").run();
    expect(await mine.run(['give-up-key'], confirming(mine))).toBe(0);
    expect(left()).not.toContain(keyId);
    expect(left()).not.toContain(second.row.keyId);

    await savePendingDevice(mine.keychain, site, second.device);
    db.query('UPDATE vault_key_copies SET removed_at = 0 WHERE key_id = ?1').run(second.row.keyId);
    expect(await mine.run(['answer'])).toBe(0);
    expect(mine.err.join()).toContain(NOTICE);
    expect(await mine.run(['give-up-key'])).toBe(0);
    expect(left()).not.toContain(second.row.keyId);
    expect(await mine.keychain.get(`new device ${site}`)).toBeUndefined();
    expect(await mine.run(['answer'])).toBe(0);
    expect(mine.err.join()).not.toContain(NOTICE);
  });

  test('refused on the phone, or alone in the world, it keeps the key', async () => {
    const { mine, phone, db, site } = await holding();
    const refuse = async () => { for (const { clientId } of await phone.waitingComputers()) { await phone.disconnect(clientId); } };
    expect(await mine.run(['give-up-key'], refuse)).toBe(3);
    expect(await mine.keychain.get(`device ${site}`)).toBeDefined();
    db.query("DELETE FROM vault_key_copies WHERE key_id = 'phone'").run();
    expect(await mine.run(['give-up-key'])).toBe(1);
    expect(await mine.run(['get', 'mail', '--stdout'])).toBe(0);
  });
});
