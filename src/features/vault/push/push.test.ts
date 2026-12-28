import { describe, expect, spyOn, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createDecipheriv, createECDH, hkdfSync } from 'node:crypto';
import { createSqliteD1 } from '../../cloudflare/create-sqlite-d1.ts';
import { fromBase64url, toBase64url } from '../../crypto/base64url.ts';
import { isRecord } from '../../http-api/guards/is-record.ts';
import { createDeviceKeyPair, exportDevicePublicKey } from '../crypto/device-wrapping.ts';
import { createPushNotifier } from './create-push-notifier.ts';
import { createPushStore, MAX_PER_HOUR, MAX_PHONES, QUIET_MS } from './create-push-store.ts';
import { encryptPush } from './encrypt-push.ts';
import { isPushEndpoint } from './push-endpoint.ts';
import { importVapidKey } from './vapid-key.ts';

const ENDPOINT = 'https://fcm.googleapis.com/fcm/send/abc:def';
const P256DH = 'BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4';
const AUTH = 'BTBZMqHH6r4Tts7J_aSIgg';

const makeKey = async (): Promise<string> => {
  const pair = await crypto.subtle.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']);
  return JSON.stringify(await crypto.subtle.exportKey('jwk', pair.privateKey));
};

const partOf = (text = ''): Record<string, unknown> => {
  const value: unknown = JSON.parse(new TextDecoder().decode(fromBase64url(text)));
  return isRecord(value) ? value : {};
};

test('RFC 8291, the example of section 5', async () => {
  const point = fromBase64url('BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8');
  const jwk = { kty: 'EC', crv: 'P-256', x: toBase64url(point.slice(1, 33)), y: toBase64url(point.slice(33)) };
  const curve = { name: 'ECDH', namedCurve: 'P-256' };
  const sender = {
    publicKey: await crypto.subtle.importKey('raw', point, curve, true, []),
    privateKey: await crypto.subtle.importKey('jwk', { ...jwk, d: 'yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw' }, curve, false, ['deriveBits']),
  };
  const body = await encryptPush({ p256dh: P256DH, auth: AUTH }, new TextEncoder().encode('When I grow up, I want to be a watermelon'), {
    sender,
    salt: fromBase64url('DGv6ra1nlYgDCS1FRnbzlw'),
  });
  expect(toBase64url(body)).toBe(
    'DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN',
  );
});

test('only the service of the phone is called', () => {
  expect(isPushEndpoint(ENDPOINT)).toBe(true);
  const wrong = [
    'http://fcm.googleapis.com/x', 'https://fcm.googleapis.com.evil.test/x', 'https://evil.test/fcm.googleapis.com', 'https://fcm.googleapis.com:8443/x',
    'https://fcm.googleapis.com@evil.test/x', 'https://user@fcm.googleapis.com/x', 'https://127.0.0.1/x', 'https://googleapis.com/x', 'x', '',
  ];
  expect(wrong.filter(isPushEndpoint)).toEqual([]);
});

describe("the server's own key (RFC 8292)", () => {
  test('signs a token for the push service that the public key proves', async () => {
    const text = await makeKey();
    const key = await importVapidKey(text);
    const header = (await key?.authorize(ENDPOINT, 'https://secret.test', 1_000_000)) ?? '';
    const [, token = '', shown = ''] = /^vapid t=([\w.-]+), k=([\w-]+)$/.exec(header) ?? [];
    const [head, claims, signature] = token.split('.');
    expect(partOf(head)).toEqual({ typ: 'JWT', alg: 'ES256' });
    expect(partOf(claims)).toEqual({ aud: 'https://fcm.googleapis.com', exp: 1000 + 12 * 60 * 60, sub: 'https://secret.test' });
    expect(shown).toBe(key?.publicKey ?? '');
    const algorithm = { name: 'ECDSA', namedCurve: 'P-256', hash: 'SHA-256' };
    const publicKey = await crypto.subtle.importKey('raw', fromBase64url(shown), algorithm, false, ['verify']);
    expect(await crypto.subtle.verify(algorithm, publicKey, fromBase64url(signature ?? ''), new TextEncoder().encode(`${head}.${claims}`))).toBe(true);
    expect(header).not.toContain(String(partOf(toBase64url(new TextEncoder().encode(text)))['d']));
  });

  test.each([['missing', undefined], ['empty', ''], ['no JSON', 'x'], ['a key without its private part', '{"kty":"EC","crv":"P-256","x":"a","y":"b"}'], ['no point', '{"kty":"EC","crv":"P-256","x":"a","y":"b","d":"c"}']])(
    'is off when it is %s',
    async (_name, text) => {
      expect(await importVapidKey(text)).toBeUndefined();
    },
  );
});

/* The phone's side of RFC 8291. */
const openPush = async (pair: CryptoKeyPair, mine: Uint8Array<ArrayBuffer>, body: Uint8Array<ArrayBuffer>): Promise<string> => {
  const [salt, theirs, sealed] = [body.slice(0, 16), body.slice(21, 86), body.slice(86)];
  const ecdh = createECDH('prime256v1');
  ecdh.setPrivateKey(Buffer.from((await crypto.subtle.exportKey('jwk', pair.privateKey)).d ?? '', 'base64url'));
  const derive = (secret: Uint8Array, from: Uint8Array, info: string | Uint8Array, length: number) => new Uint8Array(hkdfSync('sha256', secret, from, info, length));
  const info = Buffer.concat([Buffer.from('WebPush: info\0'), mine, theirs]);
  const secret = derive(ecdh.computeSecret(theirs), fromBase64url(AUTH), info, 32);
  const decipher = createDecipheriv('aes-128-gcm', derive(secret, salt, 'Content-Encoding: aes128gcm\0', 16), derive(secret, salt, 'Content-Encoding: nonce\0', 12));
  decipher.setAuthTag(sealed.slice(-16));
  const opened = Buffer.concat([decipher.update(sealed.slice(0, -16)), decipher.final()]);
  return opened.subarray(0, -1).toString();
};

const build = async (answer: (url: string) => Promise<Response>) => {
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  const clock = { time: 1_000_000 };
  const store = createPushStore({ database: createSqliteD1(db), now: () => clock.time });
  const key = await importVapidKey(await makeKey());
  if (key === undefined) {
    throw new Error('no key');
  }
  const sent: { readonly url: string; readonly init: RequestInit }[] = [];
  const notifier = createPushNotifier({
    store, key, subject: 'https://secret.test', now: () => clock.time,
    fetch: async (url, init) => { sent.push({ url, init }); return answer(url); },
  });
  const phone = async (pushId: string, endpoint = `${ENDPOINT}${pushId}`) => {
    const p256dh = toBase64url(await exportDevicePublicKey(await createDeviceKeyPair()));
    return { pushId, endpoint, p256dh, auth: AUTH };
  };
  return { store, sent, clock, notifier, notify: (vaultId: string) => notifier.tell(vaultId, 'ask'), phone };
};

describe('telling the phones (AP-3.1)', () => {
  test('every phone gets the same empty news, and nothing about the request', async () => {
    const { store, sent, notify, phone } = await build(async () => new Response(undefined, { status: 201 }));
    /* Long, as the headers hold random text. */
    const vaultId = 'vault-00000000000001';
    await store.save(vaultId, await phone('a'));
    await store.save(vaultId, await phone('b'));
    await store.save('v2', await phone('c'));
    await notify(vaultId);
    expect(sent.map(({ url }) => url).sort()).toEqual([`${ENDPOINT}a`, `${ENDPOINT}b`]);
    const { init } = sent[0] ?? {};
    expect(init).toMatchObject({ method: 'POST', redirect: 'manual', headers: { ttl: '3600', urgency: 'high', 'content-encoding': 'aes128gcm' } });
    expect(JSON.stringify(init?.headers)).not.toContain(vaultId);
  });

  test('says one of two words, and nothing else', async () => {
    const { store, sent, clock, notifier } = await build(async () => new Response(undefined, { status: 201 }));
    const pair = await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
    const mine = await exportDevicePublicKey(pair);
    await store.save('v1', { pushId: 'p', endpoint: `${ENDPOINT}p`, p256dh: toBase64url(mine), auth: AUTH });
    await notifier.tell('v1', 'connect');
    await notifier.tell('v1', 'connect');
    clock.time += QUIET_MS;
    await notifier.tellLate('v1', async () => 'ask');
    const words = await Promise.all(sent.map(({ init }) => (init.body instanceof Uint8Array ? openPush(pair, mine, Uint8Array.from(init.body)) : undefined)));
    expect(words).toEqual(['connect', 'ask']);
  });

  test('at most once in 30 seconds for a vault; what was held back is made up for once', async () => {
    const { store, sent, clock, notifier, phone } = await build(async () => new Response(undefined, { status: 201 }));
    await store.save('v1', await phone('a'));
    await store.save('v2', await phone('b'));
    await notifier.tellLate('v1', async () => 'ask');
    expect(sent).toHaveLength(0);
    await Promise.all([notifier.tell('v1', 'ask'), notifier.tell('v1', 'ask'), notifier.tell('v2', 'ask')]);
    expect(sent).toHaveLength(2);
    clock.time += QUIET_MS - 1;
    await notifier.tell('v1', 'ask');
    await notifier.tellLate('v1', async () => 'ask');
    expect(sent).toHaveLength(2);
    clock.time += 1;
    await Promise.all([notifier.tellLate('v1', async () => 'ask'), notifier.tellLate('v1', async () => 'ask'), notifier.tellLate('v2', async () => 'ask')]);
    expect(sent.map(({ url }) => url.slice(-1)).sort()).toEqual(['a', 'a', 'b']);
    clock.time += QUIET_MS;
    await notifier.tellLate('v1', async () => 'ask');
    expect(sent).toHaveLength(3);
    await notifier.tell('v1', 'ask');
    expect(sent).toHaveLength(4);
  });

  test('at most 20 in any hour; the next one follows when there is room', async () => {
    const { store, sent, clock, notifier, phone } = await build(async () => new Response(undefined, { status: 201 }));
    await store.save('v1', await phone('a'));
    const start = clock.time;
    while (sent.length < MAX_PER_HOUR && clock.time < start + 60 * 60 * 1000) {
      await notifier.tell('v1', 'ask');
      clock.time += QUIET_MS;
    }
    expect(sent).toHaveLength(MAX_PER_HOUR);
    await notifier.tell('v1', 'ask');
    clock.time = start + 60 * 60 * 1000 - 1;
    await notifier.tellLate('v1', async () => 'ask');
    expect(sent).toHaveLength(MAX_PER_HOUR);
    clock.time += 1;
    await notifier.tellLate('v1', async () => 'ask');
    await notifier.tell('v1', 'ask');
    expect(sent).toHaveLength(MAX_PER_HOUR + 1);
  });

  test('an address the service does not know any more is deleted, one that fails for now is kept', async () => {
    const log = spyOn(console, 'error').mockImplementation(() => undefined);
    const answers: Record<string, () => Promise<Response>> = {
      a: async () => new Response(undefined, { status: 410 }),
      b: async () => new Response(undefined, { status: 404 }),
      c: async () => new Response(undefined, { status: 500 }),
      d: () => Promise.reject(new Error(`cannot reach ${ENDPOINT}`)),
      e: async () => Response.redirect('https://evil.test'),
    };
    const { store, sent, notify, phone } = await build((url) => answers[url.slice(-1)]?.() ?? Promise.reject(new Error('unexpected')));
    for (const pushId of Object.keys(answers)) {
      await store.save('v1', await phone(pushId));
    }
    await notify('v1');
    expect(sent).toHaveLength(5);
    expect((await store.list('v1')).map(({ pushId }) => pushId)).toEqual(['c', 'd', 'e']);
    expect(JSON.stringify(log.mock.calls)).not.toContain('googleapis');
    log.mockRestore();
  });

  test('a newer address of the phone survives the end of the old one; a foreign one is never called', async () => {
    const { store, sent, notify, phone } = await build(async () => new Response(undefined, { status: 201 }));
    const old = await phone('a');
    await store.save('v1', old);
    await store.save('v1', await phone('a', `${ENDPOINT}new`));
    await store.drop('v1', old);
    expect((await store.list('v1')).map(({ endpoint }) => endpoint)).toEqual([`${ENDPOINT}new`]);
    await store.save('v1', await phone('a', 'https://127.0.0.1/x'));
    await notify('v1');
    expect(sent).toEqual([]);
    expect(await store.list('v1')).toEqual([]);
  });

  test('a limited number of phones; one of them may still change its address', async () => {
    const { store, phone } = await build(async () => new Response());
    for (const index of Array.from({ length: MAX_PHONES }).keys()) {
      expect(await store.save('v1', await phone(`p${index}`))).toBe(true);
    }
    expect(await store.save('v1', await phone('more'))).toBe(false);
    expect(await store.save('v1', await phone('p0', `${ENDPOINT}new`))).toBe(true);
    await store.remove('v1', 'p0');
    expect(await store.save('v1', await phone('more'))).toBe(true);
  });
});
