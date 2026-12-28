import { describe, expect, test } from 'bun:test';
import { createHmac } from 'node:crypto';
import { toBase64url } from '../../crypto/base64url.ts';
import { askHashOf, openAnswer, openAsk, sealAnswer, sealAsk } from './approval-sealing.ts';
import { createDeviceKeyPair, exportDevicePublicKey, unwrapForDevice, wrapForDevice } from './device-wrapping.ts';
import { deriveLinkKey, exportLinkKey, linkCheckOf } from './link-key.ts';

const VK = new Uint8Array(32).fill(7);
const link = { vaultId: 'v1', clientId: 'c1', label: 'laptop' } as const;
const place = { vaultId: 'v1', clientId: 'c1', requestId: 'r1' } as const;
const bytes = (text: string) => new TextEncoder().encode(text);
const written = async (key: CryptoKey) => toBase64url(await exportLinkKey(key));

describe('link key (AP-1.3)', () => {
  test('is derived again to the same bytes, and to others for another vault, computer or label', async () => {
    const same = await written(await deriveLinkKey(VK, link));
    expect(await written(await deriveLinkKey(VK, link))).toBe(same);
    const others = [{ ...link, vaultId: 'v2' }, { ...link, clientId: 'c2' }, { ...link, label: 'other' }];
    for (const other of others) {
      expect(await written(await deriveLinkKey(VK, other))).not.toBe(same);
    }
    expect(await written(await deriveLinkKey(new Uint8Array(32), link))).not.toBe(same);
    expect(same).not.toBe(toBase64url(VK));
  });

  test('HKDF-SHA-256 without a salt, by a second implementation', async () => {
    const hmac = (key: Uint8Array, data: Uint8Array) => createHmac('sha256', key).update(data).digest();
    const extracted = hmac(new Uint8Array(32), VK);
    const info = bytes('["vault/link/v1","v1","c1","laptop"]');
    const expected = hmac(extracted, Uint8Array.from([...info, 1]));
    expect(await written(await deriveLinkKey(VK, link))).toBe(toBase64url(expected));
  });

  test('reaches the computer that asked, and only as a link key', async () => {
    const computer = await createDeviceKeyPair();
    const key = await deriveLinkKey(VK, link);
    const wrapped = (await wrapForDevice('v1', await exportDevicePublicKey(computer), key, 'link')) ?? new Uint8Array();
    const opened = await unwrapForDevice('v1', computer, wrapped, 'link');
    expect(opened && (await written(opened))).toBe(await written(key));
    expect(await unwrapForDevice('v1', computer, wrapped)).toBeUndefined();
    expect(await unwrapForDevice('v2', computer, wrapped, 'link')).toBeUndefined();
    expect(await unwrapForDevice('v1', await createDeviceKeyPair(), wrapped, 'link')).toBeUndefined();
  });

  test('both ends show the same check code, a key put in by the server another one', async () => {
    const code = await linkCheckOf(await deriveLinkKey(VK, link), link);
    expect(code).toMatch(/^[0-9A-F]{4} [0-9A-F]{4}$/);
    expect(await linkCheckOf(await deriveLinkKey(VK, link), link)).toBe(code);
    expect(await linkCheckOf(await deriveLinkKey(new Uint8Array(32), link), link)).not.toBe(code);
  });
});

describe('asks and answers (AP-4.1)', () => {
  test('open to the same bytes', async () => {
    const key = await deriveLinkKey(VK, link);
    const ask = await sealAsk(key, place, bytes('ask'));
    expect(await openAsk(key, place, ask)).toEqual(bytes('ask'));
    expect(await openAnswer(key, place, await askHashOf(ask), await sealAnswer(key, place, ask, bytes('answer')))).toEqual(bytes('answer'));
  });

  test.each([
    ['vault', { ...place, vaultId: 'v2' }],
    ['computer', { ...place, clientId: 'c2' }],
    ['request', { ...place, requestId: 'r2' }],
  ])('do not open as those of another %s', async (_name, other) => {
    const key = await deriveLinkKey(VK, link);
    const ask = await sealAsk(key, place, bytes('ask'));
    expect(await openAsk(key, other, ask)).toBeUndefined();
    expect(await openAnswer(key, other, await askHashOf(ask), await sealAnswer(key, place, ask, bytes('answer')))).toBeUndefined();
  });

  test('an answer belongs to the exact bytes of its ask, even when the text is the same', async () => {
    const key = await deriveLinkKey(VK, link);
    const [ask, again] = [await sealAsk(key, place, bytes('ask')), await sealAsk(key, place, bytes('ask'))];
    const answer = await sealAnswer(key, place, ask, bytes('answer'));
    expect(await openAnswer(key, place, await askHashOf(again), answer)).toBeUndefined();
  });

  test('neither is taken for the other, and another link opens nothing', async () => {
    const key = await deriveLinkKey(VK, link);
    const ask = await sealAsk(key, place, bytes('ask'));
    const answer = await sealAnswer(key, place, ask, bytes('answer'));
    expect(await openAsk(key, place, answer)).toBeUndefined();
    expect(await openAnswer(key, place, await askHashOf(ask), ask)).toBeUndefined();
    const stranger = await deriveLinkKey(VK, { ...link, clientId: 'c2' });
    expect(await openAsk(stranger, place, ask)).toBeUndefined();
    expect(await openAnswer(stranger, place, await askHashOf(ask), answer)).toBeUndefined();
  });

  test('the size tells only the step of the padding (AP-2.3)', async () => {
    const key = await deriveLinkKey(VK, link);
    const sizes = await Promise.all([1, 40, 200].map(async (size) => (await sealAsk(key, place, new Uint8Array(size))).length));
    expect(new Set(sizes).size).toBe(1);
  });
});
