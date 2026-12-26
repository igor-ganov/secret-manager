import type { EntryChange, StoredEntry } from '../store/vault-store.ts';
import type { RemoteVault, VaultTransport } from './vault-transport.ts';

const apply = (entries: readonly StoredEntry[], change: EntryChange): readonly StoredEntry[] => {
  const others = entries.filter(({ entryId }) => entryId !== change.entryId);
  switch (change.kind) {
    case 'put':
      return [...others, { entryId: change.entryId, version: change.version, body: change.body }];
    case 'remove':
      return others;
  }
};

/* A server for tests; `replace` plays one that lies. */
export const createMemoryTransport = (): VaultTransport & {
  readonly replace: (state: RemoteVault | undefined) => void;
} => {
  let state: RemoteVault | undefined;
  return {
    load: async () => state,
    create: async (vault) => {
      if (state !== undefined) {
        return false;
      }
      state = { ...vault, revision: 0, entries: [] };
      return true;
    },
    commit: async ({ base, manifest, changes }) => {
      if (state?.revision !== base) {
        return false;
      }
      state = { ...state, revision: base + 1, manifest, entries: changes.reduce(apply, state.entries) };
      return true;
    },
    replace: (next) => {
      state = next;
    },
  };
};
