import { z } from 'zod';
import { fromBase64url, toBase64url } from '../../crypto/base64url.ts';

type Bytes = Uint8Array<ArrayBuffer>;

export const ENTRY_KINDS = ['password', 'key', 'file', 'note'] as const;

/* V-3.1. The description says what the entry opens and why it exists. */
export type VaultEntry = {
  readonly name: string;
  readonly kind: (typeof ENTRY_KINDS)[number];
  readonly value: Bytes;
  readonly description: string;
  readonly group: string;
  readonly login?: string | undefined;
  readonly address?: string | undefined;
  readonly expires?: string | undefined;
};

/* Loose: a field of a newer client survives a change made by this one. */
const stored = z.looseObject({
  name: z.string(),
  kind: z.enum(ENTRY_KINDS),
  value: z.string(),
  description: z.string(),
  group: z.string(),
  login: z.string().optional(),
  address: z.string().optional(),
  expires: z.string().optional(),
});

export const encodeEntry = (entry: VaultEntry): Bytes =>
  new TextEncoder().encode(JSON.stringify({ ...entry, value: toBase64url(entry.value) }));

export const decodeEntry = (body: Bytes): VaultEntry | undefined => {
  try {
    const parsed = stored.safeParse(JSON.parse(new TextDecoder().decode(body)));
    return parsed.success ? { ...parsed.data, value: fromBase64url(parsed.data.value) } : undefined;
  } catch {
    return undefined;
  }
};
