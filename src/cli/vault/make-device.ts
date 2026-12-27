import { toBase64url } from '../../features/crypto/base64url.ts';
import { createPortableKeyPair, exportDevicePublicKey, wrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import type { StoredKey } from '../../features/vault/store/vault-store.ts';
import { newKeyId, type ConsoleDevice } from './console-device.ts';

/* A new key for this computer, and the vault key wrapped for it. */
export const makeDevice = async (
  vaultId: string,
  vaultKey: CryptoKey,
  label: string,
): Promise<{ readonly device: ConsoleDevice; readonly row: StoredKey } | undefined> => {
  const pair = await createPortableKeyPair();
  const keyId = newKeyId();
  const wrapped = await wrapForDevice(vaultId, await exportDevicePublicKey(pair), vaultKey);
  return wrapped === undefined
    ? undefined
    : { device: { vaultId, keyId, pair, seen: 0 }, row: { keyId, kind: 'device', label, wrapped: toBase64url(wrapped) } };
};
