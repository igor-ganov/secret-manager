import type { D1Database } from '../cloudflare/d1-types.ts';
import { createSsoAccess } from './access/create-sso-access.ts';
import { createVaultApi } from './api/create-vault-api.ts';
import { createVaultStore } from './store/create-vault-store.ts';

export type VaultEnv = {
  readonly DB: D1Database;
  readonly SSO_ISSUER?: string | undefined;
  /* The resource the vault's access tokens are issued for. */
  readonly VAULT_AUDIENCE?: string | undefined;
  /* The one person the vault opens for: their subject at the SSO. */
  readonly VAULT_OWNER_SUB?: string | undefined;
};

export type WorkerVault = {
  readonly handle: (request: Request) => Promise<Response>;
  readonly sweep: () => Promise<void>;
};

/* Without all three settings there is no vault at all: a forgotten one must
   not open it to anybody. */
export const createWorkerVault = (
  { DB, SSO_ISSUER, VAULT_AUDIENCE, VAULT_OWNER_SUB }: VaultEnv,
  now: () => number,
): WorkerVault | undefined => {
  if (!SSO_ISSUER || !VAULT_AUDIENCE || !VAULT_OWNER_SUB) {
    return undefined;
  }
  const store = createVaultStore({ database: DB, now });
  const access = createSsoAccess({ issuer: SSO_ISSUER, audience: VAULT_AUDIENCE, ownerSubject: VAULT_OWNER_SUB });
  return { handle: createVaultApi({ store, access }), sweep: store.sweep };
};
