import { z } from 'zod';
import { VAULT_KEY_KINDS } from '../store/vault-store.ts';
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

type Dependencies = {
  readonly url: string;
  readonly accessToken: () => Promise<string>;
  readonly fetch: (url: string, init: RequestInit) => Promise<Response>;
};

export class VaultHttpError extends Error {
  readonly status: number;
  constructor(status: number) {
    super(`The vault server answered ${status}.`);
    this.name = 'VaultHttpError';
    this.status = status;
  }
}

/* The statuses a caller handles are answers; any other one is an error. */
export const createHttpTransport = ({ url, accessToken, fetch }: Dependencies): VaultTransport => {
  const call = async (method: string, path: string, expected: readonly number[], body?: unknown): Promise<Response> => {
    const response = await fetch(`${url}${path}`, {
      method,
      headers: { authorization: `Bearer ${await accessToken()}`, 'content-type': 'application/json' },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    if (!expected.includes(response.status)) {
      throw new VaultHttpError(response.status);
    }
    return response;
  };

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
