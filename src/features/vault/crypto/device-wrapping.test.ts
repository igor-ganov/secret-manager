import { describe, expect, test } from 'bun:test';
import { createVaultKey } from './create-vault-key.ts';
import { createDeviceKeyPair, exportDevicePublicKey, unwrapForDevice, wrapForDevice } from './device-wrapping.ts';
import { openEntry, sealEntry } from './entry-sealing.ts';

const place = { vaultId: 'v1', entryId: 'e1', version: 1 } as const;
const body = new TextEncoder().encode('x');

describe('vault key for a paired device (V-2.5)', () => {
  test('the paired device opens entries', async () => {
    const key = await createVaultKey();
    const device = await createDeviceKeyPair();
    const wrapped = await wrapForDevice('v1', await exportDevicePublicKey(device), key);
    const unwrapped = wrapped && (await unwrapForDevice('v1', device, wrapped));
    expect(unwrapped && (await openEntry(unwrapped, place, await sealEntry(key, place, body)))).toEqual(body);
  });

  test('another device, another vault and a damaged copy get nothing', async () => {
    const device = await createDeviceKeyPair();
    const wrapped = await wrapForDevice('v1', await exportDevicePublicKey(device), await createVaultKey());
    if (wrapped === undefined) {
      throw new Error('wrapping failed');
    }
    expect(await unwrapForDevice('v1', await createDeviceKeyPair(), wrapped)).toBeUndefined();
    expect(await unwrapForDevice('v2', device, wrapped)).toBeUndefined();
    expect(await unwrapForDevice('v1', device, wrapped.slice(0, 70))).toBeUndefined();
    expect(await unwrapForDevice('v1', device, new Uint8Array(wrapped.length))).toBeUndefined();
  });

  test('refuses to wrap for something that is not a public key', async () => {
    expect(await wrapForDevice('v1', new Uint8Array(65), await createVaultKey())).toBeUndefined();
  });

  test('the private key cannot be exported', async () => {
    const device = await createDeviceKeyPair();
    expect(device.privateKey.extractable).toBe(false);
  });
});
