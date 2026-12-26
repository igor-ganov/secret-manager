import { toBase64url } from '../../crypto/base64url.ts';
import { sealEntry } from '../crypto/entry-sealing.ts';
import { sealManifest, type Manifest } from '../crypto/manifest.ts';
import type { EntryChange, StoredKey } from '../store/vault-store.ts';
import { openRemoteVault, type OpenedEntry, type OpenedVault, type VaultRefusal } from './open-remote-vault.ts';
import type { SeenRevision } from './seen-revision.ts';
import { encodeEntry, type VaultEntry } from './vault-entry.ts';
import type { VaultTransport } from './vault-transport.ts';

export type EntryEdit =
  | { readonly kind: 'put'; readonly entryId: string; readonly entry: VaultEntry }
  | { readonly kind: 'remove'; readonly entryId: string };

export type VaultView =
  | { readonly kind: 'ok'; readonly revision: number; readonly entries: readonly OpenedEntry[] }
  | VaultRefusal;

export type UpdateOutcome = { readonly kind: 'ok' } | { readonly kind: 'busy' } | VaultRefusal;

type Dependencies = {
  readonly transport: VaultTransport;
  readonly vaultKey: CryptoKey;
  readonly vaultId: string;
  readonly seen: SeenRevision;
};

const ATTEMPTS = 5;

const nextManifest = ({ revision, entries }: Manifest, edits: readonly EntryEdit[]): Manifest => ({
  revision: revision + 1,
  entries: edits.reduce<Readonly<Record<string, number>>>((versions, { kind, entryId }) => {
    const { [entryId]: version = 0, ...others } = versions;
    return kind === 'put' ? { ...others, [entryId]: version + 1 } : others;
  }, entries),
});

export const createVaultClient = ({ transport, vaultKey, vaultId, seen }: Dependencies) => {
  const load = async (): Promise<OpenedVault> => {
    const remote = await transport.load();
    if (remote === undefined) {
      return { kind: 'no-vault' };
    }
    const opened = await openRemoteVault(vaultKey, remote, vaultId, await seen.get());
    if (opened.kind === 'ok') {
      await seen.raise(opened.manifest.revision);
    }
    return opened;
  };

  const sealedManifest = async (manifest: Manifest): Promise<string> =>
    toBase64url(await sealManifest(vaultKey, vaultId, manifest));

  const changeOf =
    (manifest: Manifest) =>
    async (edit: EntryEdit): Promise<EntryChange> => {
      const { entryId } = edit;
      if (edit.kind === 'remove') {
        return { kind: 'remove', entryId };
      }
      const version = manifest.entries[entryId] ?? 1;
      const body = toBase64url(await sealEntry(vaultKey, { vaultId, entryId, version }, encodeEntry(edit.entry)));
      return { kind: 'put', entryId, version, body };
    };

  const attempt = async (
    plan: (entries: readonly OpenedEntry[]) => readonly EntryEdit[],
    left: number,
  ): Promise<UpdateOutcome> => {
    const opened = await load();
    if (opened.kind !== 'ok') {
      return opened;
    }
    const edits = plan(opened.entries);
    if (edits.length === 0) {
      return { kind: 'ok' };
    }
    const manifest = nextManifest(opened.manifest, edits);
    const saved = await transport.commit({
      base: opened.manifest.revision,
      manifest: await sealedManifest(manifest),
      changes: await Promise.all(edits.map(changeOf(manifest))),
    });
    if (saved) {
      await seen.raise(manifest.revision);
      return { kind: 'ok' };
    }
    return left > 1 ? attempt(plan, left - 1) : { kind: 'busy' };
  };

  return {
    create: async (keys: readonly StoredKey[]): Promise<boolean> =>
      transport.create({ vaultId, manifest: await sealedManifest({ revision: 0, entries: {} }), keys }),

    open: async (): Promise<VaultView> => {
      const opened = await load();
      return opened.kind === 'ok'
        ? { kind: 'ok', revision: opened.manifest.revision, entries: opened.entries }
        : opened;
    },

    /* `plan` gets the current entries and says what to change. When another
       device was faster it is asked again, about the new state. */
    update: (plan: (entries: readonly OpenedEntry[]) => readonly EntryEdit[]): Promise<UpdateOutcome> =>
      attempt(plan, ATTEMPTS),
  };
};
