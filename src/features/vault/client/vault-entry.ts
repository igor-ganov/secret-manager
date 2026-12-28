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
export const entryFields = z.looseObject({
  name: z.string(),
  kind: z.enum(ENTRY_KINDS),
  value: z.string(),
  description: z.string(),
  group: z.string(),
  login: z.string().optional(),
  address: z.string().optional(),
  expires: z.string().optional(),
});

export const fieldsOf = (entry: VaultEntry): z.infer<typeof entryFields> => ({ ...entry, value: toBase64url(entry.value) });

/* Throws on a value that is not base64url. */
export const entryOf = (fields: z.infer<typeof entryFields>): VaultEntry => ({ ...fields, value: fromBase64url(fields.value) });

export const encodeEntry = (entry: VaultEntry): Bytes => new TextEncoder().encode(JSON.stringify(fieldsOf(entry)));

export const decodeEntry = (body: Bytes): VaultEntry | undefined => {
  try {
    const parsed = entryFields.safeParse(JSON.parse(new TextDecoder().decode(body)));
    return parsed.success ? entryOf(parsed.data) : undefined;
  } catch {
    return undefined;
  }
};
