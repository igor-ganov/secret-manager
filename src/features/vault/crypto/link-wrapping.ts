import { unwrapWithPair, wrapForPublicKey } from './device-wrapping.ts';
import { unwrapVaultKey, wrapVaultKey } from './key-wrapping.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* `connectSecret`: the one-time secret of the link that the computer showed. */
export type LinkWrapping = { readonly vaultId: string; readonly clientId: string; readonly connectSecret: Bytes };

const mix = async (agreed: Bytes, connectSecret: Bytes): Promise<Bytes> =>
  new Uint8Array(await crypto.subtle.digest('SHA-256', Uint8Array.from([...agreed, ...connectSecret])));

/* Anybody can wrap a key for a public key. Only somebody who has seen the
   computer's link can do it with the secret mixed in, so neither the server nor
   the holder of a sign-in can give a computer a link key of their own. */
export const wrapLinkKey = ({ vaultId, clientId, connectSecret }: LinkWrapping, publicKey: Bytes, linkKey: CryptoKey): Promise<Bytes | undefined> =>
  wrapForPublicKey(publicKey, async (agreed) =>
    wrapVaultKey({ kind: 'link', vaultId, clientId, secret: await mix(agreed, connectSecret) }, linkKey),
  );

export const unwrapLinkKey = ({ vaultId, clientId, connectSecret }: LinkWrapping, pair: CryptoKeyPair, wrapped: Bytes): Promise<CryptoKey | undefined> =>
  unwrapWithPair(pair, wrapped, async (agreed, rest) =>
    unwrapVaultKey({ kind: 'link', vaultId, clientId, secret: await mix(agreed, connectSecret) }, rest),
  );
