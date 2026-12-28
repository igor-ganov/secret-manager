import { describe, expect, test } from 'bun:test';
import { randomBase64url, toBase64url } from '../../crypto/base64url.ts';
import { formatConnectLink, parseConnectLink } from './connect-link.ts';
import { isConnectProof, proveConnect } from './connect-proof.ts';
import { createDeviceKeyPair, exportDevicePublicKey, unwrapForDevice, wrapForDevice } from './device-wrapping.ts';
import { fingerprintOf } from './fingerprint.ts';
import { deriveLinkKey, exportLinkKey } from './link-key.ts';
import { unwrapLinkKey, wrapLinkKey } from './link-wrapping.ts';

const SITE = 'https://secret.test';
const secret = new Uint8Array(32).fill(3);
const other = new Uint8Array(32).fill(4);
const claim = { clientId: 'c1', label: 'laptop', publicKey: 'cHVi' } as const;
const at = { vaultId: 'v1', clientId: 'c1', connectSecret: secret } as const;
const linkKey = () => deriveLinkKey(new Uint8Array(32).fill(7), { vaultId: 'v1', clientId: 'c1', label: 'laptop' });

describe('the link of a computer that wants to connect (design §3)', () => {
  test('survives being shown and opened; the secret is only behind the #', () => {
    const link = { clientId: randomBase64url(12), secret };
    const shown = formatConnectLink(SITE, link);
    expect(parseConnectLink(` ${shown}\n`)).toEqual(link);
    const { pathname, search, hash } = new URL(shown);
    expect([pathname, search, hash]).toEqual(['/connect', '', `#v1.${link.clientId}.${toBase64url(secret)}`]);
  });

  test('anything else is not one', () => {
    const shown = formatConnectLink(SITE, { clientId: 'c1', secret });
    for (const wrong of ['', `${SITE}/connect`, shown.replace('#v1', '#v2'), shown.replace('/connect', '/pair'), shown.slice(0, -1), `${shown}a`, shown.replace('https', 'http'), shown.replace('c1', '')]) {
      expect(parseConnectLink(wrong)).toBeUndefined();
    }
  });
});

describe('the proof of a computer', () => {
  test('holds for exactly what it said about itself', async () => {
    const proof = await proveConnect(secret, claim);
    expect(await isConnectProof(secret, claim, proof)).toBe(true);
    for (const changed of [{ ...claim, clientId: 'c2' }, { ...claim, label: 'Laptop' }, { ...claim, publicKey: 'b3Ro' }]) {
      expect(await isConnectProof(secret, changed, proof)).toBe(false);
    }
  });

  test('cannot be made or guessed without the secret', async () => {
    expect(await isConnectProof(secret, claim, await proveConnect(other, claim))).toBe(false);
    for (const junk of ['', '%', toBase64url(new Uint8Array(32)), (await proveConnect(secret, claim)).slice(0, 20)]) {
      expect(await isConnectProof(secret, claim, junk)).toBe(false);
    }
  });
});

describe('the wrapped link key', () => {
  test('opens for the computer whose link the phone has seen', async () => {
    const pair = await createDeviceKeyPair();
    const key = await linkKey();
    const wrapped = (await wrapLinkKey(at, await exportDevicePublicKey(pair), key)) ?? new Uint8Array();
    const opened = await unwrapLinkKey(at, pair, wrapped);
    expect(opened && toBase64url(await exportLinkKey(opened))).toBe(toBase64url(await exportLinkKey(key)));
    for (const wrong of [{ ...at, connectSecret: other }, { ...at, vaultId: 'v2' }, { ...at, clientId: 'c2' }]) {
      expect(await unwrapLinkKey(wrong, pair, wrapped)).toBeUndefined();
    }
    expect(await unwrapLinkKey(at, await createDeviceKeyPair(), wrapped)).toBeUndefined();
    expect(await unwrapForDevice('v1', pair, wrapped)).toBeUndefined();
  });

  test('a key wrapped by somebody who knows the public key only does not open', async () => {
    const pair = await createDeviceKeyPair();
    const publicKey = await exportDevicePublicKey(pair);
    const forged = [
      await wrapLinkKey({ ...at, connectSecret: new Uint8Array(32) }, publicKey, await linkKey()),
      await wrapLinkKey({ ...at, connectSecret: new Uint8Array(0) }, publicKey, await linkKey()),
      await wrapForDevice('v1', publicKey, await linkKey()),
      new Uint8Array(200),
    ];
    for (const wrapped of forged) {
      expect(await unwrapLinkKey(at, pair, wrapped ?? new Uint8Array())).toBeUndefined();
    }
  });
});

test('a fingerprint shows 80 bits', async () => {
  expect(await fingerprintOf(new TextEncoder().encode('abc'))).toBe('BA78 16BF 8F01 CFEA 4141');
});
