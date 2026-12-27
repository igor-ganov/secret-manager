export type StoredVault = { readonly vaultId: string; readonly revision: number; readonly manifest: string };

/* `pairing` and `request` are steps on the way to a `device`: they end by themselves. */
export const VAULT_KEY_KINDS = ['passkey', 'device', 'recovery', 'pairing', 'request'] as const;
export type VaultKeyKind = (typeof VAULT_KEY_KINDS)[number];

export type StoredKey = {
  readonly keyId: string;
  readonly kind: VaultKeyKind;
  readonly label: string;
  readonly wrapped: string;
};

export type StoredEntry = { readonly entryId: string; readonly version: number; readonly body: string };

export type StoredVersion = StoredEntry & { readonly createdAt: number };

export type NewVault = {
  readonly vaultId: string;
  readonly subject: string;
  readonly manifest: string;
  readonly keys: readonly StoredKey[];
};

export type EntryChange =
  | (StoredEntry & { readonly kind: 'put' })
  | { readonly kind: 'remove'; readonly entryId: string };

export type VaultCommit = {
  /* The revision the client worked from. */
  readonly base: number;
  readonly manifest: string;
  readonly changes: readonly EntryChange[];
};

/* Opaque rows only: manifests, wrapped keys and bodies are sealed text. */
export type VaultStore = {
  /* `false` when this person already has a vault. */
  readonly create: (vault: NewVault) => Promise<boolean>;
  readonly find: (subject: string) => Promise<StoredVault | undefined>;
  /* All changes and the new manifest, or, when `base` is stale, nothing and `false`. */
  readonly commit: (vaultId: string, commit: VaultCommit) => Promise<boolean>;
  readonly listCurrent: (vaultId: string) => Promise<readonly StoredEntry[]>;
  readonly history: (vaultId: string, entryId: string) => Promise<readonly StoredVersion[]>;
  readonly listKeys: (vaultId: string) => Promise<readonly StoredKey[]>;
  /* `false` when a key with this id exists; it is never replaced. */
  readonly addKey: (vaultId: string, key: StoredKey) => Promise<boolean>;
  /* `false` for an unknown key, the paper one and the last one: nobody may be locked out. */
  readonly removeKey: (vaultId: string, keyId: string) => Promise<boolean>;
  readonly sweep: () => Promise<void>;
};
