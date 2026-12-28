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
const answerContext = ({ vaultId, clientId, requestId }: AskPlace, askHash: string): Bytes =>
  bindContext('vault/answer/v1', vaultId, clientId, requestId, askHash);

/* All the computer keeps of an ask while it waits. */
export const askHashOf = async (sealedAsk: Bytes): Promise<string> =>
  toBase64url(new Uint8Array(await crypto.subtle.digest('SHA-256', sealedAsk)));

const open = async (linkKey: CryptoKey, context: Bytes, sealed: Bytes): Promise<Bytes | undefined> => {
  const padded = await decryptBytes(linkKey, context, sealed);
  return padded === undefined ? undefined : unpad(padded);
};

export const sealAsk = (linkKey: CryptoKey, place: AskPlace, ask: Bytes): Promise<Bytes> =>
  encryptBytes(linkKey, askContext(place), pad(ask));

export const openAsk = (linkKey: CryptoKey, place: AskPlace, sealedAsk: Bytes): Promise<Bytes | undefined> =>
  open(linkKey, askContext(place), sealedAsk);

export const sealAnswer = async (linkKey: CryptoKey, place: AskPlace, sealedAsk: Bytes, answer: Bytes): Promise<Bytes> =>
  encryptBytes(linkKey, answerContext(place, await askHashOf(sealedAsk)), pad(answer));

export const openAnswer = (
  linkKey: CryptoKey,
  place: AskPlace,
  askHash: string,
  sealedAnswer: Bytes,
): Promise<Bytes | undefined> => open(linkKey, answerContext(place, askHash), sealedAnswer);
