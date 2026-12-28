import { z } from 'zod';
import { MAX_SEALED } from '../approval/approval-messages.ts';
import { VAULT_KEY_KINDS } from '../store/vault-store.ts';

/* 1 MiB written as base64url twice (inside the entry, then sealed) with room
   for its fields; a D1 row holds 2,000,000 bytes. */
const MAX_BODY = MAX_SEALED;
const MAX_CHANGES = 200;

export const sealed = (max: number) => z.string().min(1).max(max).regex(/^[\w-]+$/);
export const id = z.string().min(1).max(64).regex(/^[\w-]+$/);

const key = z.strictObject({
  keyId: id,
  kind: z.enum(VAULT_KEY_KINDS),
  label: z.string().min(1).max(100),
  wrapped: sealed(1000),
});

const change = z.discriminatedUnion('kind', [
  z.strictObject({ kind: z.literal('put'), entryId: id, version: z.int().positive(), body: sealed(MAX_BODY) }),
  z.strictObject({ kind: z.literal('remove'), entryId: id }),
]);

export const createVaultRequest = z.strictObject({
  vaultId: id.min(16),
  manifest: sealed(MAX_BODY),
  /* Without a paper copy one lost computer would lose everything (V-2.4). */
  keys: z.array(key).max(20).refine((keys) => keys.some(({ kind }) => kind === 'recovery')),
});

export const commitRequest = z.strictObject({
  base: z.int().nonnegative(),
  manifest: sealed(MAX_BODY),
  changes: z.array(change).max(MAX_CHANGES),
});

/* The paper copy is made with the vault; a second one could only get in its way. */
export const addKeyRequest = key.refine(({ kind }) => kind !== 'recovery');
