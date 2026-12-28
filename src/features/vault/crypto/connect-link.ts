import { fromBase64url, toBase64url } from '../../crypto/base64url.ts';

type Bytes = Uint8Array<ArrayBuffer>;

export const CONNECT_PATH = '/connect';

/* v1.<client>.<secret>; base64url has no dots. */
const SHOWN = /^https:\/\/[^/#?\s]+\/connect#v1\.([\w-]{1,64})\.([\w-]{43})$/;

/* Shown by the computer that wants to connect, opened by the phone. */
export type ConnectLink = { readonly clientId: string; readonly secret: Bytes };

/* The secret stands behind `#`: no browser sends it to a server. */
export const formatConnectLink = (site: string, { clientId, secret }: ConnectLink): string =>
  `${site}${CONNECT_PATH}#v1.${clientId}.${toBase64url(secret)}`;

export const parseConnectLink = (text: string): ConnectLink | undefined => {
  const [, clientId, secret] = SHOWN.exec(text.trim()) ?? [];
  return clientId === undefined || secret === undefined ? undefined : { clientId, secret: fromBase64url(secret) };
};
