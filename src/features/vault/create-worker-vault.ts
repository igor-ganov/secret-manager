import type { D1Database } from '../cloudflare/d1-types.ts';
import type { RequestHandler } from '../app/create-app-request-handler.ts';
import { createSsoAccess } from './access/create-sso-access.ts';
import { createVaultApi } from './api/create-vault-api.ts';
import { createApprovalRoutes, type OwnerNotifier } from './approval/approval-routes.ts';
import { createApprovalStore } from './approval/create-approval-store.ts';
import { createPushNotifier } from './push/create-push-notifier.ts';
import { createPushStore } from './push/create-push-store.ts';
import { importVapidKey } from './push/vapid-key.ts';
import { createVaultStore } from './store/create-vault-store.ts';

export type VaultEnv = {
  readonly DB: D1Database;
  readonly SSO_ISSUER?: string | undefined;
  /* The resource the vault's access tokens are issued for. */
  readonly VAULT_AUDIENCE?: string | undefined;
  /* The one person the vault opens for: their subject at the SSO. */
  readonly VAULT_OWNER_SUB?: string | undefined;
  /* A JWK; without it the vault works and nobody is notified. */
  readonly VAPID_PRIVATE_KEY?: string | undefined;
};

export type WorkerVault = {
  readonly handle: RequestHandler;
  readonly sweep: () => Promise<void>;
};

const SILENT: OwnerNotifier = { tell: async () => undefined, tellLate: async () => undefined };

/* Without the first three settings there is no vault at all: a forgotten one
   must not open it to anybody. */
export const createWorkerVault = (
  { DB, SSO_ISSUER, VAULT_AUDIENCE, VAULT_OWNER_SUB, VAPID_PRIVATE_KEY }: VaultEnv,
  now: () => number,
  send: (url: string, init: RequestInit) => Promise<Response> = (url, init) => fetch(url, init),
): WorkerVault | undefined => {
  if (!SSO_ISSUER || !VAULT_AUDIENCE || !VAULT_OWNER_SUB) {
    return undefined;
  }
  const store = createVaultStore({ database: DB, now });
  const access = createSsoAccess({ issuer: SSO_ISSUER, audience: VAULT_AUDIENCE, ownerSubject: VAULT_OWNER_SUB });
  const approvals = createApprovalStore({ database: DB, now });
  const push = createPushStore({ database: DB, now });
  const subject = new URL(VAULT_AUDIENCE).origin;

  /* The key is read once per isolate, when it is needed first. */
  let api: Promise<{ readonly handle: RequestHandler; readonly notifier: OwnerNotifier }> | undefined;
  const createApi = async () => {
    const key = await importVapidKey(VAPID_PRIVATE_KEY);
    const notifier = key === undefined ? SILENT : createPushNotifier({ store: push, key, subject, fetch: send, now });
    const more = createApprovalRoutes({ store: approvals, push, pushKey: key?.publicKey, notifier, now });
    return { handle: createVaultApi({ store, access, more }), notifier };
  };

  /* The computer that asked may have stopped waiting, so nobody else would do it. */
  const tellLate = async (): Promise<void> => {
    const { notifier } = await (api ??= createApi());
    await Promise.all((await approvals.vaultsWithOpenAsks()).map((vaultId) => notifier.tellLate(vaultId, async () => (await approvals.openNews(vaultId)) ?? 'ask')));
  };

  return {
    handle: async (request, background) => (await (api ??= createApi())).handle(request, background),
    sweep: async () => {
      await Promise.all([store.sweep(), approvals.sweep(), tellLate()]);
    },
  };
};
