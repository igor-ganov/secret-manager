import type { NewVault, StoredEntry, StoredKey, StoredVault, VaultCommit } from '../store/vault-store.ts';

export type RemoteVault = StoredVault & {
  readonly keys: readonly StoredKey[];
  readonly entries: readonly StoredEntry[];
};

/* The server as a client sees it: sealed text in both directions. */
export type VaultTransport = {
  readonly load: () => Promise<RemoteVault | undefined>;
  /* `false` when there is a vault already. */
  readonly create: (vault: Omit<NewVault, 'subject'>) => Promise<boolean>;
  /* `false` when the vault has moved on from `base`. */
  readonly commit: (commit: VaultCommit) => Promise<boolean>;
  /* `false` when the id is taken. */
  readonly addKey: (key: StoredKey) => Promise<boolean>;
  /* `false` when there is no such key, or it is the last one. */
  readonly removeKey: (keyId: string) => Promise<boolean>;
};
