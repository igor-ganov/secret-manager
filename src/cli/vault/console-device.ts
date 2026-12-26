import { z } from 'zod';
import { fromBase64url, randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import type { SeenRevision } from '../../features/vault/client/seen-revision.ts';
import type { RemoteVault } from '../../features/vault/client/vault-transport.ts';
import { exportDeviceKeyPair, importDeviceKeyPair, unwrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import type { Keychain } from './keychain.ts';

/* What this console keeps in the system's password store for one vault. */
export type ConsoleDevice = { readonly vaultId: string; readonly keyId: string; readonly pair: CryptoKeyPair; readonly seen: number };

const stored = z.object({ vaultId: z.string(), keyId: z.string(), pair: z.string(), seen: z.int().nonnegative() });

export const newKeyId = (): string => randomBase64url(12);

const nameOf = (site: string): string => `device ${site}`;

export const saveDevice = async (keychain: Keychain, site: string, { pair, ...rest }: ConsoleDevice): Promise<void> =>
  keychain.set(nameOf(site), JSON.stringify({ ...rest, pair: toBase64url(await exportDeviceKeyPair(pair)) }));

export const loadDevice = async (keychain: Keychain, site: string): Promise<ConsoleDevice | undefined> => {
  const text = await keychain.get(nameOf(site));
  if (text === undefined) {
    return undefined;
  }
  const { pair, ...rest } = stored.parse(JSON.parse(text));
  return { ...rest, pair: await importDeviceKeyPair(fromBase64url(pair)) };
};

/* The highest revision stays on this computer, next to the key. */
export const seenOf = (keychain: Keychain, site: string, device: ConsoleDevice): SeenRevision => {
  let highest = device.seen;
  return {
    get: async () => highest,
    raise: async (revision) => {
      if (revision > highest) {
        highest = revision;
        await saveDevice(keychain, site, { ...device, seen: highest });
      }
    },
  };
};

/* `undefined` when the vault has no copy of its key for this device. */
export const unlockWith = async (device: ConsoleDevice, remote: RemoteVault): Promise<CryptoKey | undefined> => {
  const copy = remote.keys.find(({ keyId, kind }) => keyId === device.keyId && kind === 'device');
  return copy === undefined || remote.vaultId !== device.vaultId
    ? undefined
    : unwrapForDevice(device.vaultId, device.pair, fromBase64url(copy.wrapped));
};
