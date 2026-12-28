import { toBase64url } from '../../crypto/base64url.ts';
import { bindContext } from './bind-context.ts';

type Bytes = Uint8Array<ArrayBuffer>;

export const CONNECT_NONCE_BYTES = 32;

/* What a computer says about itself. Keys and nonces are in base64url here and
   below, exactly as they were sent. */
export type ConnectClaim = { readonly clientId: string; readonly label: string; readonly publicKey: string };

/* The phone's half, made when the owner opens the request. */
export type Meeting = { readonly phoneKey: string; readonly phoneNonce: string };

export type ConnectTranscript = ConnectClaim & Meeting & { readonly vaultId: string; readonly nonce: string };

const hashOf = async (context: Bytes): Promise<Bytes> => new Uint8Array(await crypto.subtle.digest('SHA-256', context));

/* Sent before the phone has said anything: from then on the computer, or
   whoever stands in between, cannot choose its nonce to get a wanted code. */
export const commitTo = async ({ clientId, label, publicKey }: ConnectClaim, nonce: string): Promise<string> =>
  toBase64url(await hashOf(bindContext('vault/connect-commit/v1', clientId, label, publicKey, nonce)));

/* Everything both sides have to agree on. */
export const transcriptOf = ({ vaultId, clientId, label, publicKey, phoneKey, phoneNonce, nonce }: ConnectTranscript): Promise<Bytes> =>
  hashOf(bindContext('vault/connect-code/v1', vaultId, clientId, label, publicKey, phoneKey, phoneNonce, nonce));

const CODE_BYTES = 6;
const CODES = 1_000_000;

/* Six digits from 48 bits: no code is likelier than another by more than one
   in a hundred million. */
export const connectCodeOf = (transcript: Bytes): string => {
  const number = transcript.slice(0, CODE_BYTES).reduce((sum, byte) => sum * 256 + byte, 0);
  return String(number % CODES).padStart(6, '0');
};

/* `123 456`, on both screens. */
export const shownCode = (code: string): string => `${code.slice(0, 3)} ${code.slice(3)}`;
