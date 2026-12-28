import { agreeAsReceiver, agreeAsSender } from './device-wrapping.ts';
import { unwrapVaultKey, wrapVaultKey, type WrappingSecret } from './key-wrapping.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* `transcript`: of the code that the owner compared. */
export type MetLink = { readonly vaultId: string; readonly clientId: string; readonly transcript: Bytes };

const secretOf = async ({ vaultId, clientId, transcript }: MetLink, agreed: Bytes): Promise<WrappingSecret> => ({
  kind: 'link',
  vaultId,
  clientId,
  secret: new Uint8Array(await crypto.subtle.digest('SHA-256', Uint8Array.from([...agreed, ...transcript]))),
});

/* By the phone, with the pair it showed at the meeting: the computer opens it
   only with this public key and only if both saw the same code. */
export const wrapMetLink = async (met: MetLink, phone: CryptoKeyPair, computerKey: Bytes, linkKey: CryptoKey): Promise<Bytes | undefined> => {
  const agreed = await agreeAsSender(phone, computerKey);
  return agreed === undefined ? undefined : wrapVaultKey(await secretOf(met, agreed), linkKey);
};

export const unwrapMetLink = async (met: MetLink, computer: CryptoKeyPair, phoneKey: Bytes, wrapped: Bytes): Promise<CryptoKey | undefined> => {
  const agreed = await agreeAsReceiver(computer, phoneKey);
  return agreed === undefined ? undefined : unwrapVaultKey(await secretOf(met, agreed), wrapped);
};
