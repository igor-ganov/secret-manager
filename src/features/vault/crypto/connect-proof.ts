import { fromBase64url, toBase64url } from '../../crypto/base64url.ts';
import { bindContext } from './bind-context.ts';

type Bytes = Uint8Array<ArrayBuffer>;

export const CONNECT_SECRET_BYTES = 32;

/* What a computer says about itself; `publicKey` in base64url. */
export type ConnectClaim = { readonly clientId: string; readonly label: string; readonly publicKey: string };

const HMAC = { name: 'HMAC', hash: 'SHA-256', length: 256 } as const;

const proofKeyOf = async (secret: Bytes, clientId: string): Promise<CryptoKey> =>
  crypto.subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: bindContext('vault/connect/v1', clientId) },
    await crypto.subtle.importKey('raw', secret, 'HKDF', false, ['deriveKey']),
    HMAC,
    false,
    ['sign', 'verify'],
  );

const messageOf = ({ clientId, label, publicKey }: ConnectClaim): Bytes =>
  bindContext('vault/connect-request/v1', clientId, label, publicKey);

/* Made by the computer. The server passes it on and cannot make one: it never
   sees the secret, which goes to the phone in the link. */
export const proveConnect = async (secret: Bytes, claim: ConnectClaim): Promise<string> =>
  toBase64url(new Uint8Array(await crypto.subtle.sign('HMAC', await proofKeyOf(secret, claim.clientId), messageOf(claim))));

/* Checked by the phone before anything is shown to the owner. */
export const isConnectProof = async (secret: Bytes, claim: ConnectClaim, proof: string): Promise<boolean> => {
  try {
    return await crypto.subtle.verify('HMAC', await proofKeyOf(secret, claim.clientId), fromBase64url(proof), messageOf(claim));
  } catch {
    return false;
  }
};
