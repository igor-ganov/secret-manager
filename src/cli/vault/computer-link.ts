import { z } from 'zod';
import { fromBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { exportDeviceKeyPair, importDeviceKeyPair } from '../../features/vault/crypto/device-wrapping.ts';
import { exportLinkKey, importLinkKey } from '../../features/vault/crypto/link-key.ts';
import type { Keychain } from './keychain.ts';

/* What a connected computer keeps: enough to ask, nothing that opens the vault. */
export type ComputerLink = { readonly vaultId: string; readonly clientId: string; readonly linkKey: CryptoKey };

/* A connection the owner has not answered. `secret`: goes to the phone in the
   link and never to the server. `sent`: the server took the connection. */
export type PendingLink = {
  readonly clientId: string;
  readonly pair: CryptoKeyPair;
  readonly secret: Uint8Array<ArrayBuffer>;
  readonly madeAt: number;
  readonly sent: boolean;
};

const storedLink = z.object({ vaultId: z.string(), clientId: z.string(), linkKey: z.string() });
const storedPending = z.object({ clientId: z.string(), pair: z.string(), secret: z.string(), madeAt: z.number(), sent: z.boolean() });

const nameOf = (site: string): string => `link ${site}`;
const pendingOf = (site: string): string => `new link ${site}`;

export const loadLink = async (keychain: Keychain, site: string): Promise<ComputerLink | undefined> => {
  const text = await keychain.get(nameOf(site));
  if (text === undefined) {
    return undefined;
  }
  const { linkKey, ...rest } = storedLink.parse(JSON.parse(text));
  return { ...rest, linkKey: await importLinkKey(fromBase64url(linkKey)) };
};

export const removeLink = (keychain: Keychain, site: string): Promise<void> => keychain.remove(nameOf(site));

export const loadPendingLink = async (keychain: Keychain, site: string): Promise<PendingLink | undefined> => {
  const text = await keychain.get(pendingOf(site));
  if (text === undefined) {
    return undefined;
  }
  const { pair, secret, ...rest } = storedPending.parse(JSON.parse(text));
  return { ...rest, secret: fromBase64url(secret), pair: await importDeviceKeyPair(fromBase64url(pair)) };
};

export const savePendingLink = async (keychain: Keychain, site: string, { pair, secret, ...rest }: PendingLink): Promise<void> =>
  keychain.set(pendingOf(site), JSON.stringify({ ...rest, secret: toBase64url(secret), pair: toBase64url(await exportDeviceKeyPair(pair)) }));

export const removePendingLink = (keychain: Keychain, site: string): Promise<void> => keychain.remove(pendingOf(site));

/* The private key and the secret go only after the link has been read back: the owner gives it once. */
export const saveLink = async (keychain: Keychain, site: string, { linkKey, ...rest }: ComputerLink): Promise<boolean> => {
  const text = JSON.stringify({ ...rest, linkKey: toBase64url(await exportLinkKey(linkKey)) });
  await keychain.set(nameOf(site), text);
  if ((await keychain.get(nameOf(site))) !== text) {
    return false;
  }
  await removePendingLink(keychain, site);
  return true;
};
