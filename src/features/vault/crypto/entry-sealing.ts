import { decryptBytes, encryptBytes } from './aes-gcm.ts';
import { bindContext } from './bind-context.ts';
import { pad, unpad } from './padding.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* Where a sealed row belongs; opening it anywhere else fails (V-2.2). */
export type EntryPlace = { readonly vaultId: string; readonly entryId: string; readonly version: number };

const contextOf = ({ vaultId, entryId, version }: EntryPlace): Bytes =>
  bindContext('vault/entry/v1', vaultId, entryId, version);

export const sealEntry = (vaultKey: CryptoKey, place: EntryPlace, body: Bytes): Promise<Bytes> =>
  encryptBytes(vaultKey, contextOf(place), pad(body));

export const openEntry = async (vaultKey: CryptoKey, place: EntryPlace, sealed: Bytes): Promise<Bytes | undefined> => {
  const padded = await decryptBytes(vaultKey, contextOf(place), sealed);
  return padded === undefined ? undefined : unpad(padded);
};
