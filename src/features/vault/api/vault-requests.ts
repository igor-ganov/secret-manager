import { z } from 'zod';

/* 1 MiB sealed and written as base64url, with room for the entry's fields. */
const MAX_BODY = 1_500_000;
const MAX_CHANGES = 200;

const sealed = (max: number) => z.string().min(1).max(max).regex(/^[\w-]+$/);
const id = z.string().min(1).max(64).regex(/^[\w-]+$/);

const key = z.strictObject({
  keyId: id,
  kind: z.enum(['passkey', 'device', 'recovery']),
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
  keys: z.array(key).min(1).max(20),
});

export const commitRequest = z.strictObject({
  base: z.int().nonnegative(),
  manifest: sealed(MAX_BODY),
  changes: z.array(change).max(MAX_CHANGES),
});

export const addKeyRequest = key;
