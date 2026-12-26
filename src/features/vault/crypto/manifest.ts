import { isRecord } from '../../http-api/guards/is-record.ts';
import { decryptBytes, encryptBytes } from './aes-gcm.ts';
import { bindContext } from './bind-context.ts';
import { pad, unpad } from './padding.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* Which version of every entry is current, sealed by the client. */
export type Manifest = { readonly revision: number; readonly entries: Readonly<Record<string, number>> };

export type OpenedManifest =
  | { readonly kind: 'ok'; readonly manifest: Manifest }
  | { readonly kind: 'rolled-back'; readonly revision: number; readonly lastSeen: number }
  | { readonly kind: 'unreadable' };

const contextOf = (vaultId: string): Bytes => bindContext('vault/manifest/v1', vaultId);

const isCount = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value >= 0;

const isCounts = (value: unknown): value is Readonly<Record<string, number>> =>
  isRecord(value) && Object.values(value).every(isCount);

const parse = (body: Bytes): Manifest | undefined => {
  try {
    const value: unknown = JSON.parse(new TextDecoder().decode(body));
    return isRecord(value) && isCount(value['revision']) && isCounts(value['entries'])
      ? { revision: value['revision'], entries: value['entries'] }
      : undefined;
  } catch {
    return undefined;
  }
};

export const sealManifest = (vaultKey: CryptoKey, vaultId: string, manifest: Manifest): Promise<Bytes> =>
  encryptBytes(vaultKey, contextOf(vaultId), pad(new TextEncoder().encode(JSON.stringify(manifest))));

/* `lastSeen` is the highest revision this client has met; an older state is
   the server's mistake or an attack, never something to work with (V-2.2). */
export const openManifest = async (
  vaultKey: CryptoKey,
  vaultId: string,
  sealed: Bytes,
  lastSeen: number,
): Promise<OpenedManifest> => {
  const padded = await decryptBytes(vaultKey, contextOf(vaultId), sealed);
  const body = padded === undefined ? undefined : unpad(padded);
  const manifest = body === undefined ? undefined : parse(body);
  if (manifest === undefined) {
    return { kind: 'unreadable' };
  }
  return manifest.revision < lastSeen
    ? { kind: 'rolled-back', revision: manifest.revision, lastSeen }
    : { kind: 'ok', manifest };
};
