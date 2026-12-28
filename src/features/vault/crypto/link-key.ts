import { bindContext } from './bind-context.ts';
import { VAULT_KEY_ALGORITHM } from './create-vault-key.ts';
import { shortCodeOf } from './fingerprint.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* The connected computer a link key belongs to. The label is part of it: a
   server that renames a computer only makes its requests unreadable. */
export type LinkPlace = { readonly vaultId: string; readonly clientId: string; readonly label: string };

const derive = async (key: Bytes, info: Bytes, bits: number): Promise<Bytes> =>
  new Uint8Array(
    await crypto.subtle.deriveBits(
      { name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info },
      await crypto.subtle.importKey('raw', key, 'HKDF', false, ['deriveBits']),
      bits,
    ),
  );

export const importLinkKey = (raw: Bytes): Promise<CryptoKey> =>
  crypto.subtle.importKey('raw', raw, VAULT_KEY_ALGORITHM, true, ['encrypt', 'decrypt']);

export const exportLinkKey = async (linkKey: CryptoKey): Promise<Bytes> =>
  new Uint8Array(await crypto.subtle.exportKey('raw', linkKey));

/* Done by the phone, which holds the bytes of the vault key; here for the tests
   and the vectors. A computer never derives a link key, it is given one. */
export const deriveLinkKey = async (vaultKey: Bytes, { vaultId, clientId, label }: LinkPlace): Promise<CryptoKey> =>
  importLinkKey(await derive(vaultKey, bindContext('vault/link/v1', vaultId, clientId, label), 256));

/* The same on both screens only when both hold the same link key. The server
   can wrap a key of its own for the computer, but cannot learn this code, so it
   cannot look for a key that shows the same one. */
export const linkCheckOf = async (linkKey: CryptoKey, { vaultId, clientId }: Omit<LinkPlace, 'label'>): Promise<string> =>
  shortCodeOf(await derive(await exportLinkKey(linkKey), bindContext('vault/link-check/v1', vaultId, clientId), 32));
