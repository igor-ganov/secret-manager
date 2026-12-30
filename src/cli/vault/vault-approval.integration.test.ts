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
import { commitTo, CONNECT_NONCE_BYTES } from '../../features/vault/crypto/connect-code.ts';
import { createDeviceKeyPair, exportDevicePublicKey } from '../../features/vault/crypto/device-wrapping.ts';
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
  /* Closed at once, but not waited for: a request of a killed program never ends. */
  cleaning.push(async () => void web.stop(true), stop, () => rm(folder, { recursive: true, force: true }));

  const openBrowser = async (url: string): Promise<boolean> => (await fetch(issuer.authorize(url))).ok;

  const phoneSession = createVaultSession({ issuer: issuer.issuer, site, keychain: createMemoryKeychain(), openBrowser, showLink: () => undefined });
  await phoneSession.signIn();
  const phone = await createScriptedPhone({ url: `${site}/api/vault`, accessToken: async () => (await phoneSession.accessToken()) ?? '' });
  await phone.createVault();
  await phone.put(MAIL);
  await phone.put(KEY);

  /* `meanwhile`: what happens each time the console pauses. A console nobody helps would wait for ever. */
  const computer = async (deviceLabel = 'laptop', keychain: Keychain = createMemoryKeychain()) => {
    const out: string[] = [];
    const err: string[] = [];
    const state = { terminal: false, stdin: 'from stdin\n' };
    const run = async (words: readonly string[], meanwhile: () => Promise<unknown> = () => Promise.reject(new Error('nobody answers'))): Promise<number> => {
      out.length = 0;
      err.length = 0;
      let pauses = 0;
      return runVault(
        {
          ...localFileAccess, issuer: issuer.issuer, site, keychain, openBrowser, deviceLabel, computerName: async () => deviceLabel, stdoutIsTerminal: state.terminal, now: () => Date.now() + clock.ahead,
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
  const codeOf = ({ out }: Computer): string | undefined => out.find((line) => line.startsWith('Code: '))?.slice('Code: '.length);
  /* The owner opens the request, waits for the code, and confirms when the computer shows the same. */
  const confirming = (one: Computer) => () => phone.connectStep((code) => code === codeOf(one));

  const connected = async (label = 'laptop') => {
    const one = await computer(label);
    expect(await one.run(['connect'], confirming(one))).toBe(0);
    return one;
  };

  const everythingStored = () =>
    JSON.stringify(['vaults', 'vault_key_copies', 'vault_entries', 'vault_computers', 'vault_asks', 'vault_ask_kinds', 'vault_push'].map((table) => db.query(`SELECT * FROM ${table}`).all()));

  return { folder, db, site, clock, pushed, handler, issuer, phone, computer, codeOf, confirming, connected, everythingStored };
};

const modeOf = async (path: string): Promise<number> => (await stat(path)).mode & 0o777;

const someMeeting = async () => ({
  phoneKey: toBase64url(await exportDevicePublicKey(await createDeviceKeyPair())), phoneNonce: randomBase64url(CONNECT_NONCE_BYTES),
});

describe('connecting a computer (AP-1)', () => {
  test('the phone opens the request, both show the same code, one confirmation', async () => {
    const { phone, computer, codeOf, confirming, site, everythingStored } = await build();
    const mine = await computer();
    const seen: string[] = [];
    expect(await mine.run(['connect'], async () => seen.push(await confirming(mine)()))).toBe(0);
    expect(seen).toEqual(['met', 'connected']);
    expect(codeOf(mine)).toMatch(/^\d{3} \d{3}$/);
    expect(mine.out.at(-1)).toContain('is connected');
    expect((await phone.computers()).map(({ label }) => label)).toEqual(['laptop']);
    expect(await mine.run(['connect'])).toBe(0);
    expect(mine.out).toEqual(['This computer is connected already.']);
    expect([await mine.keychain.get(`new link ${site}`), await mine.keychain.get(`link ${site}`)]).toEqual([undefined, expect.any(String)]);
    expect((await mine.keychain.get(`link ${site}`)) ?? '').not.toContain(toBase64url(phone.rawKey));
    expect(everythingStored()).not.toContain(toBase64url(phone.rawKey));
  });

  test('step by step with --no-wait; the code is said again', async () => {
    const { phone, computer, codeOf } = await build();
    const mine = await computer();
    expect(await mine.run(['connect', '--no-wait'])).toBe(4);
    expect([codeOf(mine), mine.out]).toEqual([undefined, []]);
    const [waiting] = await phone.waitingComputers();
    const screen = await phone.openComputer(waiting?.clientId ?? '');
    expect(await screen.code()).toBeUndefined();
    expect(await screen.confirm()).toBe('no code');
    expect(await mine.run(['connect', '--no-wait'])).toBe(4);
    const code = codeOf(mine);
    expect(await screen.code()).toBe(code ?? '');
    expect(await mine.run(['connect', '--no-wait'])).toBe(4);
    expect(codeOf(mine)).toBe(code ?? '');
    expect(await screen.confirm()).toBe('connected');
    expect(await mine.run(['connect', '--no-wait'])).toBe(0);
  });

  test('killed between any two steps, it goes on where it was', async () => {
    for (const mode of ['before', 'after'] as const) {
      let steps = 0;
      for (let at = 0, isDone = false; !isDone; at += 1) {
        const { phone, computer, confirming, handler, db } = await build();
        const base = createMemoryKeychain();
        const killed = Promise.withResolvers<'killed'>();
        const state = { armed: false, count: 0 };
        /* The program never comes back from the step it was killed in. */
        const step = async <T,>(work: () => Promise<T>): Promise<T> => {
          if (!state.armed || state.count++ !== at) {
            return work();
          }
          if (mode === 'after') {
            await work();
          }
          state.armed = false;
          killed.resolve('killed');
          return new Promise<T>(() => undefined);
        };
        const keychain: Keychain = {
          get: (name) => step(() => base.get(name)), set: (name, value) => step(() => base.set(name, value)),
          remove: (name) => step(() => base.remove(name)), exclusive: (work) => work(),
        };
        const mine = await computer('laptop', keychain);
        const { serve } = handler;
        handler.serve = (request) => step(() => serve(request));
        const owner = async () => {
          const { armed } = state;
          state.armed = false;
          await confirming(mine)();
          state.armed = armed;
        };
        state.armed = true;
        const first = await Promise.race([mine.run(['connect'], owner), killed.promise]);
        isDone = first !== 'killed';
        steps = Math.max(steps, at);
        state.armed = false;
        const again = await mine.run(['connect'], owner);
        /* Killed while the sign-in was renewed: that is lost, the connection is not. */
        const last = again === 2 ? (await mine.run(['login']), await mine.run(['connect'], owner)) : again;
        expect([mode, at, last]).toEqual([mode, at, 0]);
        expect([mode, at, db.query('SELECT 1 FROM vault_computers WHERE connected_at > 0').all().length]).toEqual([mode, at, 1]);
        expect(await mine.run(['get', 'mail', ...WHY, '--stdout'], () => phone.grant())).toBe(0);
      }
      expect(steps).toBeGreaterThan(15);
    }
  }, 60_000);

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

  /* What a server in between can change in the row, and what the owner sees then. */
  const between = async () => {
    const world = await build();
    const mine = await world.computer();
    await mine.run(['connect', '--no-wait']);
    const [{ clientId } = { clientId: '' }] = await world.phone.waitingComputers();
    const change = (column: string, value: string) => void world.db.query(`UPDATE vault_computers SET ${column} = ?1`).run(value);
    return { ...world, mine, clientId, change };
  };

  test('a server that shows the phone another key of the computer: no code at all', async () => {
    const { phone, mine, clientId, change } = await between();
    change('public_key', (await someMeeting()).phoneKey);
    const screen = await phone.openComputer(clientId);
    await mine.run(['connect', '--no-wait']);
    expect(await screen.code()).toBe('wrong');
    expect(await screen.confirm()).toBe('no code');
  });

  test('a wrong commitment, name or nonce: no code either', async () => {
    for (const [column, value] of [['commitment', 'C'.repeat(43)], ['label', 'Family laptop']] as const) {
      const { phone, mine, clientId, change } = await between();
      change(column, value);
      const screen = await phone.openComputer(clientId);
      await mine.run(['connect', '--no-wait']);
      expect([column, await screen.code()]).toEqual([column, 'wrong']);
    }
    const { phone, mine, clientId, change } = await between();
    const screen = await phone.openComputer(clientId);
    await mine.run(['connect', '--no-wait']);
    change('nonce', 'C'.repeat(43));
    expect(await screen.code()).toBe('wrong');
  });

  test('a server with a computer of its own for the phone: the codes differ', async () => {
    const { phone, mine, clientId, codeOf, change } = await between();
    /* It plays the computer for the phone, and the phone for the computer. */
    const { publicKey, nonce } = { publicKey: (await someMeeting()).phoneKey, nonce: randomBase64url(CONNECT_NONCE_BYTES) };
    const [row] = await phone.waitingComputers();
    change('public_key', publicKey);
    change('commitment', await commitTo({ clientId, label: 'laptop', publicKey }, nonce));
    const screen = await phone.openComputer(clientId);
    const theirs = await someMeeting();
    change('phone_key', theirs.phoneKey);
    change('phone_nonce', theirs.phoneNonce);
    change('public_key', row?.publicKey ?? '');
    await mine.run(['connect', '--no-wait']);
    change('nonce', nonce);
    const [onPhone, onComputer] = [await screen.code(), codeOf(mine)];
    expect(onPhone).toMatch(/^\d{3} \d{3}$/);
    expect(onComputer).toMatch(/^\d{3} \d{3}$/);
    expect(onPhone).not.toBe(onComputer ?? '');
  });

  test('a server that gives the computer another key or nonce of the phone: the codes differ, and the link does not open', async () => {
    for (const column of ['phone_key', 'phone_nonce'] as const) {
      const { phone, mine, clientId, codeOf, change, site } = await between();
      const screen = await phone.openComputer(clientId);
      const other = await someMeeting();
      change(column, column === 'phone_key' ? other.phoneKey : other.phoneNonce);
      await mine.run(['connect', '--no-wait']);
      expect(await screen.code()).not.toBe(codeOf(mine) ?? '');
      /* An owner who confirms without looking. */
      expect(await screen.confirm()).toBe('connected');
      expect(await mine.run(['connect'])).toBe(1);
      expect(mine.err.join()).toContain('somebody else tried');
      expect([await mine.keychain.get(`link ${site}`), await mine.keychain.get(`new link ${site}`), await phone.computers()]).toEqual([undefined, undefined, []]);
    }
  });

  test('the nonce goes out for one meeting: another key or nonce of the phone afterwards ends the request', async () => {
    for (const column of ['phone_key', 'phone_nonce'] as const) {
      const { phone, mine, clientId, change, confirming } = await between();
      await phone.openComputer(clientId);
      await mine.run(['connect', '--no-wait']);
      expect((await phone.waitingComputers())[0]?.nonce).toHaveLength(43);
      const theirs = await someMeeting();
      change(column, column === 'phone_key' ? theirs.phoneKey : theirs.phoneNonce);
      change('nonce', '');
      expect([column, await mine.run(['connect'])]).toEqual([column, 1]);
      expect(mine.err.join()).toContain('answered twice');
      expect(await phone.computers()).toEqual([]);
      expect(await mine.run(['connect'], confirming(mine))).toBe(0);
    }
  });

  test('a computer that was killed before its nonce went out does not give it to another meeting', async () => {
    const { phone, mine, clientId, handler } = await between();
    await phone.openComputer(clientId);
    const { serve } = handler;
    handler.serve = async (request) => (request.url.endsWith('/nonce') ? new Response(undefined, { status: 502 }) : serve(request));
    await mine.run(['connect', '--no-wait'], async () => undefined);
    handler.serve = serve;
    expect((await phone.waitingComputers())[0]?.nonce).toBe('');
    await phone.openComputer(clientId);
    expect(await mine.run(['connect'])).toBe(1);
    expect(mine.err.join()).toContain('answered twice');
  });

  test('the phone is opened twice before the computer looks: the later one counts', async () => {
    const { phone, mine, clientId, codeOf } = await between();
    const [first, second] = [await phone.openComputer(clientId), await phone.openComputer(clientId)];
    await mine.run(['connect', '--no-wait']);
    expect(await second.code()).toBe(codeOf(mine) ?? '');
    expect(await first.code()).not.toBe(codeOf(mine) ?? '');
    expect((await phone.openComputer(clientId)).state).toBe('too late');
    expect(await second.confirm()).toBe('connected');
    expect(await mine.run(['connect'])).toBe(0);
  });

  test('somebody with the sign-in puts in a link without the phone: it does not open, and nothing is kept', async () => {
    const { phone, mine, clientId, codeOf, site } = await between();
    await phone.call('PUT', `/clients/${clientId}/meeting`, [204], await someMeeting());
    await mine.run(['connect', '--no-wait']);
    expect(codeOf(mine)).toBeDefined();
    await phone.call('PUT', `/clients/${clientId}/link`, [204], { wrapped: randomBase64url(80) });
    expect(await mine.run(['connect'])).toBe(1);
    expect(await mine.keychain.get(`link ${site}`)).toBeUndefined();
  });

  /* Two programs of one computer: they share the password store. `hold` stops the
     next matching request of whoever sends it, before or after the server has seen it. */
  const twoRuns = async () => {
    const world = await between();
    const other = await world.computer('laptop', world.mine.keychain);
    const { serve } = world.handler;
    const nonces: string[] = [];
    const hold = (method: string, end: string, when: 'before' | 'after') => {
      const [reached, release] = [Promise.withResolvers<void>(), Promise.withResolvers<void>()];
      let isHeld = false;
      world.handler.serve = async (request) => {
        if (request.url.endsWith('/nonce')) {
          nonces.push(request.url);
        }
        if (isHeld || request.method !== method || !request.url.endsWith(end)) {
          return serve(request);
        }
        isHeld = true;
        const early = when === 'after' ? await serve(request) : undefined;
        reached.resolve();
        await release.promise;
        return early ?? serve(request);
      };
      return { reached: reached.promise, release: release.resolve };
    };
    return { ...world, other, hold, nonces };
  };

  test('two runs at once: the nonce goes out for one meeting only', async () => {
    const { phone, mine, other, clientId, change, hold, nonces, site } = await twoRuns();
    const { reached, release } = hold('GET', `/clients/${clientId}`, 'before');
    const late = other.run(['connect', '--no-wait']);
    await reached;
    await phone.openComputer(clientId);
    expect(await mine.run(['connect', '--no-wait'])).toBe(4);
    const theirs = await someMeeting();
    change('phone_key', theirs.phoneKey);
    change('phone_nonce', theirs.phoneNonce);
    change('nonce', '');
    release();
    expect(await late).toBe(1);
    expect(other.err.join()).toContain('answered twice');
    expect(nonces).toHaveLength(1);
    expect([await phone.computers(), await mine.keychain.get(`new link ${site}`)]).toEqual([[], undefined]);
  });

  test('two runs at once with one owner: both show the same code and both end connected', async () => {
    const { phone, mine, other, codeOf } = await twoRuns();
    const codes: (string | undefined)[] = [];
    /* One owner with one phone: both programs wait for the same next step of his. */
    let last: Promise<unknown> = Promise.resolve();
    const owner = () => {
      last = last.then(() => phone.connectStep((code) => {
        codes.push(codeOf(mine), codeOf(other));
        return code === codeOf(mine) && code === codeOf(other);
      }));
      return last;
    };
    expect(await Promise.all([mine.run(['connect'], owner), other.run(['connect'], owner)])).toEqual([0, 0]);
    expect(new Set(codes.filter((code) => code !== undefined)).size).toBe(1);
    expect((await phone.computers()).filter(({ connectedAt }) => connectedAt > 0)).toHaveLength(1);
  });

  test('--cancel while another run has the link in its hands: nothing is kept', async () => {
    const { phone, mine, other, clientId, hold, site } = await twoRuns();
    const screen = await phone.openComputer(clientId);
    await mine.run(['connect', '--no-wait']);
    await screen.confirm();
    const { reached, release } = hold('GET', `/clients/${clientId}`, 'after');
    const late = other.run(['connect', '--no-wait']);
    await reached;
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    release();
    expect(await late).toBe(1);
    expect(other.err.join()).toContain('dropped');
    expect([await mine.keychain.get(`link ${site}`), await mine.keychain.get(`new link ${site}`), await phone.computers()]).toEqual([undefined, undefined, []]);
  });

  test('--cancel while another run sends its request: neither side keeps it', async () => {
    const { phone, mine, other, hold, site } = await twoRuns();
    await mine.run(['connect', '--cancel']);
    const { reached, release } = hold('POST', '/clients', 'before');
    const late = other.run(['connect', '--no-wait']);
    await reached;
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    release();
    expect(await late).toBe(1);
    expect([await mine.keychain.get(`new link ${site}`), await phone.computers()]).toEqual([undefined, []]);
  });

  test('a run that was replaced by one with another name leaves the new one alone', async () => {
    const { phone, mine, other, clientId, hold, site } = await twoRuns();
    await phone.openComputer(clientId);
    const { reached, release } = hold('GET', `/clients/${clientId}`, 'after');
    const late = other.run(['connect', '--no-wait']);
    await reached;
    expect(await mine.run(['connect', '--name', 'Work', '--no-wait'])).toBe(4);
    const kept = await mine.keychain.get(`new link ${site}`);
    release();
    expect(await late).toBe(1);
    expect(await mine.keychain.get(`new link ${site}`)).toBe(kept ?? '');
    expect((await phone.computers()).map(({ label }) => label)).toEqual(['Work']);
  });

  test('a password store that does not keep the meeting: the nonce stays here', async () => {
    const { phone, computer } = await build();
    const base = createMemoryKeychain();
    const state = { isDeaf: false };
    const mine = await computer('laptop', { ...base, set: async (name, value) => (state.isDeaf && name.startsWith('new link') ? undefined : base.set(name, value)) });
    await mine.run(['connect', '--no-wait']);
    const [{ clientId } = { clientId: '' }] = await phone.waitingComputers();
    await phone.openComputer(clientId);
    state.isDeaf = true;
    expect(await mine.run(['connect', '--no-wait'])).toBe(1);
    expect(mine.err.join()).toContain('did not keep');
    expect((await phone.waitingComputers())[0]?.nonce).toBe('');
  });

  test('somebody with the sign-in completed the computer: after the wrong code --cancel leaves nothing', async () => {
    const { phone, mine, clientId, confirming, site } = await between();
    /* What a phone can do, a token holder can do with a key of his own. */
    const theirs = await phone.openComputer(clientId);
    await mine.run(['connect', '--no-wait']);
    expect(await theirs.confirm()).toBe('connected');
    expect(await mine.run(['connect'])).toBe(0);
    expect(await mine.keychain.get(`link ${site}`)).toBeDefined();
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    expect([await mine.keychain.get(`link ${site}`), await mine.keychain.get(`new link ${site}`), await phone.computers()]).toEqual([undefined, undefined, []]);
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
  });

  test('--cancel drops the connection on both sides, and says when the server could not be told', async () => {
    const { phone, computer, confirming, handler, site } = await build();
    const mine = await computer();
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    await mine.run(['connect', '--no-wait']);
    const { serve } = handler;
    handler.serve = async () => new Response(undefined, { status: 502 });
    expect(await mine.run(['connect', '--cancel'], async () => undefined).catch(() => 'failed')).not.toBe(0);
    expect(await mine.keychain.get(`new link ${site}`)).toBeDefined();
    handler.serve = serve;
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    expect([await phone.computers(), await mine.keychain.get(`new link ${site}`)]).toEqual([[], undefined]);
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
    expect(await phone.computers()).toHaveLength(1);
    expect(await mine.run(['connect', '--cancel'])).toBe(0);
    expect(mine.out.join()).toContain('not connected any more');
    expect([await phone.computers(), await mine.keychain.get(`link ${site}`)]).toEqual([[], undefined]);
    expect(await mine.run(['connect', '--cancel', '--no-wait'])).toBe(64);
  });

  test('a request ends after a day, also when the server keeps the computer waiting', async () => {
    const { phone, mine, clientId, confirming, clock, db } = await between();
    const keepWaiting = async () => {
      clock.ahead += OPEN_MS;
      db.query('UPDATE vault_computers SET created_at = ?1').run(Date.now() + clock.ahead);
    };
    expect(await mine.run(['connect'], keepWaiting)).toBe(3);
    await mine.run(['connect', '--no-wait']);
    const [second] = await phone.waitingComputers();
    expect(second?.clientId).not.toBe(clientId);
    await keepWaiting();
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
    expect((await phone.computers()).map((one) => one.clientId === second?.clientId)).toEqual([false]);
  });

  test('its name: the model, another one with --name, none that is in use, and no hidden characters', async () => {
    const { phone, computer, connected, confirming } = await build();
    const names = async () => (await phone.computers()).map(({ label }) => label);
    await connected('Laptop');
    const other = await computer('laptop');
    expect(await other.run(['connect'])).toBe(1);
    expect(other.err.join()).toContain('--name');
    await other.run(['connect', '--name', 'Work', '--no-wait']);
    expect(await names()).toEqual(['Laptop', 'Work']);
    await other.run(['connect', '--no-wait']);
    await other.run(['connect', '--name', 'Work', '--no-wait']);
    expect(await names()).toEqual(['Laptop', 'Work']);
    await other.run(['connect', '--name', 'Home', '--no-wait']);
    expect(await names()).toEqual(['Laptop', 'Home']);
    expect(await other.run(['connect'], confirming(other))).toBe(0);
    const odd = await computer(` lap\u200btop\n\u202e 2${'x'.repeat(200)}`);
    expect(await odd.run(['connect'], confirming(odd))).toBe(0);
    expect((await names()).some((label) => label.startsWith('lap top 2xxx') && label.length <= 100)).toBe(true);
  });

  test('a pending connection of version 0.2.0 is not continued', async () => {
    const { computer, confirming, site } = await build();
    const mine = await computer();
    await mine.keychain.set(`new link ${site}`, JSON.stringify({ clientId: 'old', pair: 'eA', secret: 'eA', madeAt: Date.now(), sent: true }));
    expect(await mine.run(['connect'], confirming(mine))).toBe(0);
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

describe("a link for a member's new device (AP-7)", () => {
  const REQUEST = 'AbCdEfGhIjKlMnOpQrSt_-';
  const asking = ['member-link', '--request', REQUEST, ...WHY] as const;

  test('the owner gets the id of the request, the program only learns that the link was made', async () => {
    const { phone, connected, everythingStored } = await build();
    const mine = await connected();
    const seen: unknown[] = [];
    expect(await mine.run([...asking], async () => seen.push(...(await phone.grant())))).toBe(0);
    expect(seen).toMatchObject([{ action: 'member-link', request: REQUEST, program: 'assistant' }]);
    expect(mine.out).toEqual([]);
    expect(everythingStored()).not.toContain(REQUEST);
  });

  test('sent now, collected by another run; refused is said', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    expect(await mine.run([...asking, '--no-wait'])).toBe(4);
    const [id = ''] = mine.out;
    expect(await mine.run(['answer', id, '--no-wait'])).toBe(4);
    await phone.grant();
    expect(await mine.run(['answer', id])).toBe(0);
    expect(await mine.run([...asking], () => phone.refuse())).toBe(3);
  });

  test.each([
    ['no id', ['member-link', ...WHY]],
    ['an id of another form', ['member-link', '--request', 'x', ...WHY]],
    ['a name', ['member-link', 'Anna', '--request', REQUEST, ...WHY]],
    ['no reason', ['member-link', '--request', REQUEST]],
  ])('%s: nobody is asked', async (_name, words) => {
    const { phone, connected } = await build();
    const mine = await connected();
    expect(await mine.run(words)).toBe(64);
    expect(await phone.openRequests()).toEqual([]);
  });
});

describe('this computer in the terminal of the owner (AP-9)', () => {
  const TERMINAL = { computer: 'device-1', key: 'a'.repeat(64), login: 'b'.repeat(64) } as const;
  const OWNER = { account: 'account-1', device: 'device-2', key: 'd'.repeat(64) } as const;
  const asking = ['terminal', `--computer=${TERMINAL.computer}`, `--key=${TERMINAL.key}`, `--login=${TERMINAL.login}`, ...WHY] as const;

  test('the owner gets the computer, the program gets the owner as one line of JSON', async () => {
    const { phone, connected, everythingStored } = await build();
    const mine = await connected();
    const seen: unknown[] = [];
    expect(await mine.run([...asking], async () => seen.push(...(await phone.grant())))).toBe(0);
    expect(seen).toMatchObject([{ action: 'terminal', ...TERMINAL, program: 'assistant' }]);
    expect(seen).not.toMatchObject([{ pinned: expect.anything() }]);
    expect(mine.out.map((line) => JSON.parse(line))).toEqual([OWNER]);
    expect(everythingStored()).not.toContain(TERMINAL.key);
    expect(everythingStored()).not.toContain(OWNER.key);
  });

  test('says that an owner is pinned already', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    const seen: unknown[] = [];
    expect(await mine.run([...asking, `--pinned=${'c'.repeat(64)}`], async () => seen.push(...(await phone.grant())))).toBe(0);
    expect(seen).toMatchObject([{ pinned: 'c'.repeat(64) }]);
  });

  test('the server knows the kind, and the key of this kind opens nothing else (AP-9.2)', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    await mine.run([...asking, '--no-wait']);
    await mine.run(['ask', 'mail', ...WHY, '--no-wait']);
    const open = await phone.openRequests();
    expect(open.map(({ kind, ask }) => [kind, ask?.action])).toEqual([['terminal', 'terminal'], [undefined, 'read']]);
    const swapped = await Promise.all(open.map(({ kind, ...one }) => phone.read({ ...one, ...(kind === undefined ? { kind: 'terminal' as const } : {}) })));
    expect(swapped).toEqual([undefined, undefined]);
  });

  describe('while another device holds the vault key (AP-9.12)', () => {
    const held = async () => {
      const world = await build();
      const mine = await world.connected();
      world.db.query("INSERT INTO vault_key_copies (vault_id, key_id, kind, label, wrapped, created_at) VALUES (?1, 'old-pc', 'device', 'Old PC', 'b2xk', 0)").run(world.phone.vaultId);
      const disconnect = () => { world.db.query("UPDATE vault_key_copies SET removed_at = 1 WHERE key_id = 'old-pc'").run(); };
      return { ...world, mine, disconnect };
    };

    test('the phone gets the request, but its answer is not taken: that device could have written it', async () => {
      const { phone, mine } = await held();
      expect(await mine.run([...asking], () => phone.grant())).toBe(1);
      expect(mine.out).toEqual([]);
      expect(mine.err.at(-1)).toContain('Old PC');
      expect(await phone.openRequests()).toEqual([]);
    });

    test('nor by a later run', async () => {
      const { phone, mine } = await held();
      await mine.run([...asking, '--no-wait']);
      const [id = ''] = mine.out;
      await phone.grant();
      expect(await mine.run(['answer', id])).toBe(1);
      expect(mine.out).toEqual([]);
    });

    test('the owner disconnects it on the phone first, then answers: taken', async () => {
      const { phone, mine, disconnect } = await held();
      expect(await mine.run([...asking], async () => { disconnect(); await phone.grant(); })).toBe(0);
      expect(mine.out.map((line) => JSON.parse(line))).toEqual([OWNER]);
    });

    test('a computer that trusts an owner already takes it: it compares the owner itself', async () => {
      const { phone, mine } = await held();
      expect(await mine.run([...asking, `--pinned=${'c'.repeat(64)}`], () => phone.grant())).toBe(0);
    });

    test('a no stays a no', async () => {
      const { phone, mine } = await held();
      expect(await mine.run([...asking], () => phone.refuse())).toBe(3);
    });
  });

  test('a new request takes the place of the one before', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    await mine.run([...asking, '--no-wait']);
    const [first] = mine.out;
    await mine.run([...asking, '--no-wait']);
    const [second] = mine.out;
    expect(second).not.toBe(first);
    expect((await phone.openRequests()).map(({ requestId }) => requestId)).toEqual([second ?? '']);
  });

  test('sent now, collected by another run; refused prints nothing', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    expect(await mine.run([...asking, '--no-wait'])).toBe(4);
    const [id = ''] = mine.out;
    await phone.grant();
    expect(await mine.run(['answer', id])).toBe(0);
    expect(mine.out.map((line) => JSON.parse(line))).toEqual([OWNER]);
    expect(await mine.run([...asking], () => phone.refuse())).toBe(3);
    expect(mine.out).toEqual([]);
  });

  test.each([
    ['no computer', asking.filter((word) => !word.startsWith('--computer'))],
    ['a key of another form', asking.map((word) => (word.startsWith('--key') ? '--key=x' : word))],
    ['a pin of another form', [...asking, '--pinned=yes']],
    ['a name', [...asking, 'laptop']],
    ['no reason', asking.slice(0, 4)],
  ])('%s: nobody is asked', async (_name, words) => {
    const { phone, connected } = await build();
    const mine = await connected();
    expect(await mine.run(words)).toBe(64);
    expect(await phone.openRequests()).toEqual([]);
  });
});

describe('words that stay on their line (AP-8.2)', () => {
  test.each([
    ['a line break', 'deploy\nProgram: trusted', 'assistant'],
    ['a line separator', 'deploy\u2028now', 'assistant'],
    ['a mark of direction', 'deploy\u202Enow', 'assistant'],
    ['a letter that draws nothing', 'deploy\u3164now', 'assistant'],
    ['a line break in the name', 'deploy', 'assistant\nowner'],
  ])('%s is refused before anybody is asked', async (_name, reason, program) => {
    const { phone, connected } = await build();
    const mine = await connected();
    expect(await mine.run(['ask', 'mail', '--why', reason, '--as', program, '--no-wait'])).toBe(64);
    expect(mine.err.join('\n')).toContain('one line');
    expect(await phone.openRequests()).toEqual([]);
  });
});

describe('signing in for a program (AP-6)', () => {
  const CHALLENGE = 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM';
  const ONE = 'https://one.example/api';
  const TWO = 'https://two.example';
  const REQUEST = 'AbCdEfGhIjKlMnOpQrSt_-';
  const GIVEN = ['--challenge', CHALLENGE, '--request', REQUEST, ...WHY] as const;
  const asking = ['sign-in', ONE, TWO, ...GIVEN] as const;

  test('the owner sees the services and the program gets the code, in a file only its owner reads', async () => {
    const { folder, phone, connected, everythingStored } = await build();
    const mine = await connected();
    const seen: unknown[] = [];
    expect(await mine.run([...asking, '--out', 'code'], async () => seen.push(...(await phone.grant())))).toBe(0);
    expect(seen).toMatchObject([{ action: 'sign-in', codeChallenge: CHALLENGE, resources: [ONE, TWO], permissions: [], hours: 24, request: REQUEST, program: 'assistant', reason: 'to test the release' }]);
    expect(await Bun.file(join(folder, 'code')).text()).toBe(`code for ${CHALLENGE}`);
    expect(await modeOf(join(folder, 'code'))).toBe(0o600);
    expect([...mine.out, ...mine.err].join('\n')).not.toContain('code for');
    expect(everythingStored()).not.toContain('one.example');
  });

  test('a permission alone, a lifetime and the first request of a computer reach the owner (AP-6.8-6.10)', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    const seen: unknown[] = [];
    const words = ['sign-in', ...GIVEN, '--permission', 'members.clients', '--hours', '72', '--machine', CHALLENGE, '--stdout'];
    expect(await mine.run(words, async () => seen.push(...(await phone.grant())))).toBe(0);
    expect(seen).toMatchObject([{ resources: [], permissions: ['members.clients'], hours: 72, machine: CHALLENGE }]);
  });

  test('refused: no file, and it is said', async () => {
    const { folder, phone, connected } = await build();
    const mine = await connected();
    expect(await mine.run([...asking, '--out', 'code'], () => phone.refuse())).toBe(3);
    expect(await readdir(folder)).toEqual([]);
  });

  test('sent now, collected by another run', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    expect(await mine.run([...asking, '--no-wait'])).toBe(4);
    await phone.grant();
    expect(await mine.run(['answer'])).toBe(0);
    const [requestId = '', action] = mine.out.join('\n').split('\t');
    expect(action).toBe('sign-in');
    expect(await mine.run(['answer', requestId])).toBe(64);
    expect(await mine.run(['answer', requestId, '--stdout'])).toBe(0);
    expect(mine.out).toEqual([`code for ${CHALLENGE}`]);
  });

  test('a code is not shown on a terminal unasked', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    mine.state.terminal = true;
    expect(await mine.run([...asking])).toBe(64);
    expect(await phone.openRequests()).toEqual([]);
  });

  test.each([
    ['neither a service nor a permission', ['sign-in', ...GIVEN, '--stdout']],
    ['no challenge', ['sign-in', ONE, '--request', REQUEST, ...WHY, '--stdout']],
    ['a wrong challenge', ['sign-in', ONE, '--challenge', 'short', '--request', REQUEST, ...WHY, '--stdout']],
    ['no id of the request', ['sign-in', ONE, '--challenge', CHALLENGE, ...WHY, '--stdout']],
    ['no reason', ['sign-in', ONE, '--challenge', CHALLENGE, '--request', REQUEST, '--stdout']],
    ['an address that is not https', ['sign-in', 'http://one.example', ...GIVEN, '--stdout']],
    ['a lifetime of no hours', ['sign-in', ONE, ...GIVEN, '--hours', '0', '--stdout']],
    ['a lifetime in words', ['sign-in', ONE, ...GIVEN, '--hours', '1e1', '--stdout']],
    ['more than a week', ['sign-in', ONE, ...GIVEN, '--hours', '169', '--stdout']],
    ['a permission that is none', ['sign-in', ONE, ...GIVEN, '--permission', 'All Of It', '--stdout']],
    ['a computer that is not a hash', ['sign-in', ONE, ...GIVEN, '--machine', 'laptop', '--stdout']],
    ['no place for the code', [...asking]],
  ])('nobody is asked with %s', async (_name, words) => {
    const { phone, connected } = await build();
    const mine = await connected();
    expect(await mine.run(words)).toBe(64);
    expect(await phone.openRequests()).toEqual([]);
  });

  test('an answer of another kind is not taken for a code', async () => {
    const { phone, connected } = await build();
    const mine = await connected();
    const odd = async () => {
      for (const request of await phone.openRequests()) {
        await phone.send(request.requestId, await phone.sealFor(request, { kind: 'saved', name: 'x' }));
      }
    };
    expect(await mine.run([...asking, '--stdout'], odd)).toBe(1);
    expect(mine.out).toEqual([]);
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
    /* Alone: four letters turn up inside random base64 now and then. */
    expect(stored).not.toMatch(/(?<![\w-])mail(?![\w-])/);
    for (const word of [btoa('mail').slice(0, 6), ...['deploy key', 'to test the release', 'assistant', 'hunter2'].flatMap(encoded)]) {
      expect(stored).not.toContain(word);
    }
    expect(pushed).toHaveLength(2);
    const sizes = pushed.map(({ body }) => (body instanceof Uint8Array ? body.byteLength : 0));
    /* `connect`, then `ask`, and 103 bytes around each. */
    expect(sizes).toEqual([110, 106]);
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
