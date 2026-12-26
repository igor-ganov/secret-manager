import { fromBase64url } from '../../crypto/base64url.ts';
import { openEntry } from '../crypto/entry-sealing.ts';
import { openManifest, type Manifest } from '../crypto/manifest.ts';
import type { StoredEntry } from '../store/vault-store.ts';
import { decodeEntry, type VaultEntry } from './vault-entry.ts';
import type { RemoteVault } from './vault-transport.ts';

type Bytes = Uint8Array<ArrayBuffer>;

export type OpenedEntry = { readonly entryId: string; readonly version: number; readonly entry: VaultEntry };

export type VaultRefusal =
  | { readonly kind: 'no-vault' }
  /* The key does not fit, or the list of entries is damaged. */
  | { readonly kind: 'unreadable' }
  /* The server shows an older state than this device has seen. */
  | { readonly kind: 'rolled-back' }
  /* The rows are not the ones the sealed list names. */
  | { readonly kind: 'tampered' };

export type OpenedVault =
  | { readonly kind: 'ok'; readonly manifest: Manifest; readonly entries: readonly OpenedEntry[] }
  | VaultRefusal;

const bytesOf = (text: string): Bytes | undefined => {
  try {
    return fromBase64url(text);
  } catch {
    return undefined;
  }
};

const matches = ({ entries: versions }: Manifest, rows: readonly StoredEntry[]): boolean =>
  Object.keys(versions).length === rows.length &&
  new Set(rows.map(({ entryId }) => entryId)).size === rows.length &&
  rows.every(({ entryId, version }) => Object.hasOwn(versions, entryId) && versions[entryId] === version);

export const openStoredEntry = async (
  vaultKey: CryptoKey,
  vaultId: string,
  { entryId, version, body }: StoredEntry,
): Promise<OpenedEntry | undefined> => {
  const sealed = bytesOf(body);
  const opened = sealed === undefined ? undefined : await openEntry(vaultKey, { vaultId, entryId, version }, sealed);
  const entry = opened === undefined ? undefined : decodeEntry(opened);
  return entry === undefined ? undefined : { entryId, version, entry };
};

/* Nothing is shown unless the whole answer agrees with the sealed list. */
export const openRemoteVault = async (
  vaultKey: CryptoKey,
  remote: RemoteVault,
  vaultId: string,
  lastSeen: number,
): Promise<OpenedVault> => {
  const sealed = bytesOf(remote.manifest);
  const list = sealed === undefined ? undefined : await openManifest(vaultKey, vaultId, sealed, lastSeen);
  if (list?.kind !== 'ok') {
    return { kind: list?.kind ?? 'unreadable' };
  }
  const { manifest } = list;
  if (manifest.revision !== remote.revision || !matches(manifest, remote.entries)) {
    return { kind: 'tampered' };
  }
  const opened = await Promise.all(remote.entries.map((row) => openStoredEntry(vaultKey, vaultId, row)));
  const entries = opened.filter((entry) => entry !== undefined);
  return entries.length === opened.length ? { kind: 'ok', manifest, entries } : { kind: 'tampered' };
};
