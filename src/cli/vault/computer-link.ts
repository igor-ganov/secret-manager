import { z } from 'zod';
import { fromBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { exportDeviceKeyPair, importDeviceKeyPair } from '../../features/vault/crypto/device-wrapping.ts';
import { exportLinkKey, importLinkKey } from '../../features/vault/crypto/link-key.ts';
import type { Keychain } from './keychain.ts';

/* What a connected computer keeps: enough to ask, nothing that opens the vault. */
export type ComputerLink = { readonly vaultId: string; readonly clientId: string; readonly linkKey: CryptoKey };

/* The phone's half as the computer saw it first. `revealed`: the server has the nonce. */
export type SeenMeeting = { readonly vaultId: string; readonly phoneKey: string; readonly phoneNonce: string; readonly revealed: boolean };

/* A connection the owner has not answered. `sent`: the server took it. */
export type PendingLink = {
  readonly clientId: string;
  readonly label: string;
  readonly pair: CryptoKeyPair;
  readonly nonce: string;
  readonly madeAt: number;
  readonly sent: boolean;
  readonly met?: SeenMeeting | undefined;
};

const storedLink = z.object({ vaultId: z.string(), clientId: z.string(), linkKey: z.string() });
const storedMeeting = z.object({ vaultId: z.string(), phoneKey: z.string(), phoneNonce: z.string(), revealed: z.boolean() });
const storedPending = z.object({
  clientId: z.string(),
  label: z.string(),
  pair: z.string(),
  nonce: z.string(),
  madeAt: z.number(),
  sent: z.boolean(),
  met: storedMeeting.optional(),
});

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
  /* One of version 0.2.0 has nothing that could be continued. */
  const stored = storedPending.safeParse(JSON.parse(text));
  if (!stored.success) {
    return undefined;
  }
  const { pair, ...rest } = stored.data;
  return { ...rest, pair: await importDeviceKeyPair(fromBase64url(pair)) };
};

export const savePendingLink = async (keychain: Keychain, site: string, { pair, ...rest }: PendingLink): Promise<void> =>
  keychain.set(pendingOf(site), JSON.stringify({ ...rest, pair: toBase64url(await exportDeviceKeyPair(pair)) }));

export const removePendingLink = (keychain: Keychain, site: string): Promise<void> => keychain.remove(pendingOf(site));

/* The private key and the nonce go only after the link has been read back: the owner gives it once. */
export const saveLink = async (keychain: Keychain, site: string, { linkKey, ...rest }: ComputerLink): Promise<boolean> => {
  const text = JSON.stringify({ ...rest, linkKey: toBase64url(await exportLinkKey(linkKey)) });
  await keychain.set(nameOf(site), text);
  if ((await keychain.get(nameOf(site))) !== text) {
    return false;
  }
  await removePendingLink(keychain, site);
  return true;
};
