import { decryptBytes, encryptBytes } from './aes-gcm.ts';
import { bindContext } from './bind-context.ts';
import { VAULT_KEY_ALGORITHM } from './create-vault-key.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* What opens a wrapped copy of the vault key: 32 bytes of real randomness
   (a passkey's PRF output, an ECDH result, the recovery key, a pairing code), never a password
   a person made up, since HKDF does not slow guessing down. */
export type WrappingSecret = {
  readonly kind: 'passkey' | 'device' | 'recovery' | 'pairing' | 'link';
  readonly vaultId: string;
  /* The computer a link key is for; the other kinds have none. */
  readonly clientId?: string;
  readonly secret: Bytes;
};

const contextOf = ({ kind, vaultId, clientId }: WrappingSecret): Bytes =>
  bindContext(`vault/${kind}/v1`, vaultId, ...(clientId === undefined ? [] : [clientId]));

const wrappingKeyOf = async (from: WrappingSecret): Promise<CryptoKey> => {
  const base = await crypto.subtle.importKey('raw', from.secret, 'HKDF', false, ['deriveKey']);
  return crypto.subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(32), info: contextOf(from) },
    base,
    { name: 'AES-GCM', length: 256 },
    false,
    ['encrypt', 'decrypt'],
  );
};

export const wrapVaultKey = async (by: WrappingSecret, vaultKey: CryptoKey): Promise<Bytes> => {
  const raw = new Uint8Array(await crypto.subtle.exportKey('raw', vaultKey));
  return encryptBytes(await wrappingKeyOf(by), contextOf(by), raw);
};

export const unwrapVaultKey = async (by: WrappingSecret, wrapped: Bytes): Promise<CryptoKey | undefined> => {
  const raw = await decryptBytes(await wrappingKeyOf(by), contextOf(by), wrapped);
  return raw === undefined
    ? undefined
    : crypto.subtle.importKey('raw', raw, VAULT_KEY_ALGORITHM, true, ['encrypt', 'decrypt']);
};
