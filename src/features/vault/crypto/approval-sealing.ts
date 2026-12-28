import { toBase64url } from '../../crypto/base64url.ts';
import { decryptBytes, encryptBytes } from './aes-gcm.ts';
import { bindContext } from './bind-context.ts';
import { pad, unpad } from './padding.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* The request a sealed message belongs to; opened as another one it fails. */
export type AskPlace = { readonly vaultId: string; readonly clientId: string; readonly requestId: string };

const askContext = ({ vaultId, clientId, requestId }: AskPlace): Bytes =>
  bindContext('vault/ask/v1', vaultId, clientId, requestId);

/* The exact bytes of the ask are part of the answer: a server cannot show the
   owner one request and use the answer for another. */
const answerContext = async ({ vaultId, clientId, requestId }: AskPlace, sealedAsk: Bytes): Promise<Bytes> => {
  const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', sealedAsk));
  return bindContext('vault/answer/v1', vaultId, clientId, requestId, toBase64url(hash));
};

const open = async (linkKey: CryptoKey, context: Bytes, sealed: Bytes): Promise<Bytes | undefined> => {
  const padded = await decryptBytes(linkKey, context, sealed);
  return padded === undefined ? undefined : unpad(padded);
};

export const sealAsk = (linkKey: CryptoKey, place: AskPlace, ask: Bytes): Promise<Bytes> =>
  encryptBytes(linkKey, askContext(place), pad(ask));

export const openAsk = (linkKey: CryptoKey, place: AskPlace, sealedAsk: Bytes): Promise<Bytes | undefined> =>
  open(linkKey, askContext(place), sealedAsk);

export const sealAnswer = async (linkKey: CryptoKey, place: AskPlace, sealedAsk: Bytes, answer: Bytes): Promise<Bytes> =>
  encryptBytes(linkKey, await answerContext(place, sealedAsk), pad(answer));

export const openAnswer = async (
  linkKey: CryptoKey,
  place: AskPlace,
  sealedAsk: Bytes,
  sealedAnswer: Bytes,
): Promise<Bytes | undefined> => open(linkKey, await answerContext(place, sealedAsk), sealedAnswer);
