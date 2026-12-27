import { decryptBytes, encryptBytes } from '../../src/features/vault/crypto/aes-gcm.ts';
import { bindContext } from '../../src/features/vault/crypto/bind-context.ts';

type Bytes = Uint8Array<ArrayBuffer>;

const contextOf = (vaultId: string): Bytes => bindContext('vault/pairing/v1', vaultId);

const wrappingKeyOf = async (vaultId: string, secret: Bytes): Promise<CryptoKey> =>
  crypto.subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(32), info: contextOf(vaultId) },
    await crypto.subtle.importKey('raw', secret, 'HKDF', false, ['deriveKey']),
    { name: 'AES-GCM', length: 256 },
    false,
    ['encrypt', 'decrypt'],
  );

/* key-wrapping.ts with the kind `pairing`, for the test tools of the phone. */
export const wrapForPairing = async (vaultId: string, secret: Bytes, vaultKey: CryptoKey): Promise<Bytes> =>
  encryptBytes(
    await wrappingKeyOf(vaultId, secret),
    contextOf(vaultId),
    new Uint8Array(await crypto.subtle.exportKey('raw', vaultKey)),
  );

export const unwrapForPairing = async (vaultId: string, secret: Bytes, wrapped: Bytes): Promise<Bytes | undefined> =>
  decryptBytes(await wrappingKeyOf(vaultId, secret), contextOf(vaultId), wrapped);
