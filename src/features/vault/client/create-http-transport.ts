import { z } from 'zod';
import { VAULT_KEY_KINDS } from '../store/vault-store.ts';
import { createHttpCaller, VaultHttpError, type HttpCallerOptions } from './create-http-caller.ts';
import type { VaultTransport } from './vault-transport.ts';

const storedKey = z.object({ keyId: z.string(), kind: z.enum(VAULT_KEY_KINDS), label: z.string(), wrapped: z.string() });

/* The sealed state of a vault, from the server or from an export. */
export const remoteVault = z.object({
  vaultId: z.string(),
  revision: z.int().nonnegative(),
  manifest: z.string(),
  /* A kind this client does not know belongs to a newer one and is left out. */
  keys: z.array(z.unknown()).transform((rows) => rows.flatMap((row) => storedKey.safeParse(row).data ?? [])),
  entries: z.array(z.object({ entryId: z.string(), version: z.int().positive(), body: z.string() })),
});

export { VaultHttpError };

export const createHttpTransport = (options: HttpCallerOptions): VaultTransport => {
  const call = createHttpCaller(options);
  return {
    load: async () => {
      const response = await call('GET', '', [200, 404]);
      return response.status === 404 ? undefined : remoteVault.parse(await response.json());
    },
    create: async (vault) => (await call('POST', '', [201, 409], vault)).status === 201,
    commit: async (commit) => (await call('POST', '/commits', [204, 409], commit)).status === 204,
    addKey: async (key) => (await call('POST', '/keys', [204, 409], key)).status === 204,
    removeKey: async (keyId) => (await call('DELETE', `/keys/${encodeURIComponent(keyId)}`, [204, 409])).status === 204,
  };
};
