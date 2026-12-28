import { describe, expect, test } from 'bun:test';
import { createHash } from 'node:crypto';
import { toBase64url } from '../../crypto/base64url.ts';
import { commitTo, connectCodeOf, shownCode, transcriptOf } from './connect-code.ts';
import { createDeviceKeyPair, exportDevicePublicKey } from './device-wrapping.ts';
import { deriveLinkKey, exportLinkKey } from './link-key.ts';
import { unwrapMetLink, wrapMetLink } from './met-link.ts';

const claim = { clientId: 'c1', label: 'laptop "1"', publicKey: 'cHVi' } as const;
const all = { ...claim, vaultId: 'v1', phoneKey: 'cGhvbmU', phoneNonce: 'bnA', nonce: 'bmM' } as const;
const sha = (text: string) => new Uint8Array(createHash('sha256').update(text).digest());

describe('the code both screens show (design §3)', () => {
  test('the commitment and the transcript, by a second implementation', async () => {
    expect(await commitTo(claim, 'bmM')).toBe(toBase64url(sha('["vault/connect-commit/v1","c1","laptop \\"1\\"","cHVi","bmM"]')));
    expect(await transcriptOf(all)).toEqual(sha('["vault/connect-code/v1","v1","c1","laptop \\"1\\"","cHVi","cGhvbmU","bnA","bmM"]'));
  });

  test('a commitment holds for one computer and one nonce', async () => {
    const commit = await commitTo(claim, 'bmM');
    for (const [other, nonce] of [[{ ...claim, clientId: 'c2' }, 'bmM'], [{ ...claim, label: 'x' }, 'bmM'], [{ ...claim, publicKey: 'eA' }, 'bmM'], [claim, 'eA']] as const) {
      expect(await commitTo(other, nonce)).not.toBe(commit);
    }
  });

  test('every part changes the transcript', async () => {
    const same = toBase64url(await transcriptOf(all));
    for (const part of ['vaultId', 'clientId', 'label', 'publicKey', 'phoneKey', 'phoneNonce', 'nonce'] as const) {
      expect([part, toBase64url(await transcriptOf({ ...all, [part]: 'other' })) === same]).toEqual([part, false]);
    }
  });

  test('six digits, from the first 48 bits', () => {
    const bytes = (...first: readonly number[]) => Uint8Array.from([...first, ...Array.from({ length: 32 - first.length }, () => 255)]);
    expect(connectCodeOf(bytes(0, 0, 0, 0, 0, 7))).toBe('000007');
    expect(connectCodeOf(bytes(0, 0, 0, 15, 66, 65))).toBe('000001');
    expect(connectCodeOf(bytes(255, 255, 255, 255, 255, 255))).toBe(String((2n ** 48n - 1n) % 1_000_000n).padStart(6, '0'));
    expect(shownCode('012345')).toBe('012 345');
  });
});

describe('the link key after the code was compared', () => {
  const build = async () => {
    const [computer, phone, other] = [await createDeviceKeyPair(), await createDeviceKeyPair(), await createDeviceKeyPair()];
    const [computerKey, phoneKey, otherKey] = [await exportDevicePublicKey(computer), await exportDevicePublicKey(phone), await exportDevicePublicKey(other)];
    const met = { vaultId: 'v1', clientId: 'c1', transcript: await transcriptOf(all) };
    const linkKey = await deriveLinkKey(new Uint8Array(32).fill(7), { vaultId: 'v1', clientId: 'c1', label: 'laptop' });
    return { computer, phone, other, computerKey, phoneKey, otherKey, met, linkKey };
  };

  test('opens for this computer, this phone and this code only', async () => {
    const { computer, phone, other, computerKey, phoneKey, otherKey, met, linkKey } = await build();
    const wrapped = (await wrapMetLink(met, phone, computerKey, linkKey)) ?? new Uint8Array();
    const opened = await unwrapMetLink(met, computer, phoneKey, wrapped);
    expect(opened && toBase64url(await exportLinkKey(opened))).toBe(toBase64url(await exportLinkKey(linkKey)));
    expect(await unwrapMetLink(met, computer, otherKey, wrapped)).toBeUndefined();
    expect(await unwrapMetLink(met, other, phoneKey, wrapped)).toBeUndefined();
    for (const wrong of [{ ...met, vaultId: 'v2' }, { ...met, clientId: 'c2' }, { ...met, transcript: await transcriptOf({ ...all, nonce: 'eA' }) }]) {
      expect(await unwrapMetLink(wrong, computer, phoneKey, wrapped)).toBeUndefined();
    }
  });

  test('bytes that are no key are refused', async () => {
    const { computer, phone, met, linkKey } = await build();
    expect(await wrapMetLink(met, phone, new Uint8Array(65), linkKey)).toBeUndefined();
    expect(await unwrapMetLink(met, computer, new Uint8Array(3), new Uint8Array(60))).toBeUndefined();
  });
});
