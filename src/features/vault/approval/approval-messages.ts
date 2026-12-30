import { z } from 'zod';
import { entryFields, entryOf, fieldsOf, type VaultEntry } from '../client/vault-entry.ts';
import { isCodeChallenge, isPermission, isRequestId, isServiceAddress, MAX_HOURS, MAX_PERMISSIONS, MAX_SERVICES } from './service-address.ts';
import { isHex32, isTerminalId } from './terminal-ids.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* One sealed message, written as base64url; the limit of an entry. */
export const MAX_SEALED = 1_900_000;

/* How long a computer that wants to connect, and an ask, wait for the owner (AP-2.4). */
export const OPEN_MS = 24 * 60 * 60 * 1000;

/* What the owner has to read stays readable. Counted in UTF-16 units, as both
   JavaScript and Kotlin count. */
export const MAX_PROGRAM = 100;
export const MAX_REASON = 500;
export const MAX_NAMES = 50;
export const MAX_NAME = 200;

const MAX_CODE = 2_000;

/* Strict: the phone could not show the owner a field it does not know. */
const savedEntry = z.strictObject({ ...entryFields.shape, name: z.string().max(MAX_NAME) });

/* Milliseconds since 1970, as `Date.now()` gives them. */
const who = { program: z.string().max(MAX_PROGRAM), reason: z.string().min(1).max(MAX_REASON), askedAt: z.int().nonnegative() };

const listOf = (isOne: (text: string) => boolean, most: number) =>
  z.array(z.string().refine(isOne)).max(most).refine((all) => new Set(all).size === all.length);

const signIn = z
  .object({
    ...who,
    action: z.literal('sign-in'),
    codeChallenge: z.string().refine(isCodeChallenge),
    resources: listOf(isServiceAddress, MAX_SERVICES),
    permissions: listOf(isPermission, MAX_PERMISSIONS),
    hours: z.int().min(1).max(MAX_HOURS),
    request: z.string().refine(isRequestId),
    machine: z.string().refine(isCodeChallenge).exactOptional(),
  })
  .refine(({ resources, permissions }) => resources.length + permissions.length > 0);

/* Whose link it is, and into what, the phone asks the provider: a computer's words about it would only mislead (AP-7.1). */
const memberLink = z.object({ ...who, action: z.literal('member-link'), request: z.string().refine(isRequestId) });

const terminalId = z.string().refine(isTerminalId);
const hex32 = z.string().refine(isHex32);

/* The computer's name is not here: the phone shows the one the owner gave it (AP-9.1). */
const terminal = z.object({ ...who, action: z.literal('terminal'), computer: terminalId, key: hex32, login: hex32, pinned: hex32.exactOptional() });

const ask = z.discriminatedUnion('action', [
  z.object({ ...who, action: z.literal('read'), names: z.array(z.string().min(1).max(MAX_NAME)).min(1).max(MAX_NAMES) }),
  z.object({ ...who, action: z.literal('list') }),
  z.object({ ...who, action: z.literal('save'), entry: savedEntry }),
  signIn,
  memberLink,
  terminal,
]);

const readItem = z.union([
  z.object({ asked: z.string(), entry: entryFields }),
  z.object({ asked: z.string(), refused: z.literal(true) }),
  z.object({ asked: z.string(), tooLarge: z.literal(true) }),
]);

const answer = z.discriminatedUnion('kind', [
  z.object({ kind: z.literal('refused') }),
  z.object({ kind: z.literal('read'), items: z.array(readItem) }),
  z.object({
    kind: z.literal('list'),
    items: z.array(z.object({ name: z.string(), group: z.string(), description: z.string(), kind: z.string() })),
  }),
  z.object({ kind: z.literal('saved'), name: z.string() }),
  z.object({ kind: z.literal('signed-in'), code: z.string().min(1).max(MAX_CODE) }),
  z.object({ kind: z.literal('link-made') }),
  z.object({ kind: z.literal('terminal'), account: terminalId, device: terminalId, key: hex32 }),
]);

type Who = { readonly program: string; readonly reason: string; readonly askedAt: number };

export type Ask = Who &
  (
    | { readonly action: 'read'; readonly names: readonly string[] }
    | { readonly action: 'list' }
    | { readonly action: 'save'; readonly entry: VaultEntry }
    /* Only the program that asks holds what the challenge was made of. */
    | {
        readonly action: 'sign-in';
        readonly codeChallenge: string;
        readonly resources: readonly string[];
        readonly permissions: readonly string[];
        readonly hours: number;
        readonly request: string;
        /* The first time only: the provider will know the computer by it. */
        readonly machine?: string;
      }
    | { readonly action: 'member-link'; readonly request: string }
    | {
        readonly action: 'terminal';
        readonly computer: string;
        /* Its key, and the hash of the login it made for the terminal's server. */
        readonly key: string;
        readonly login: string;
        /* It trusts an owner already: a hash of whom. */
        readonly pinned?: string;
      }
  );

export type ReadItem =
  | { readonly asked: string; readonly entry: VaultEntry }
  | { readonly asked: string; readonly refused: true }
  /* The answer had no room left for it; asked for alone it fits. */
  | { readonly asked: string; readonly tooLarge: true };

export type ListedEntry = { readonly name: string; readonly group: string; readonly description: string; readonly kind: string };

export type Answer =
  | { readonly kind: 'refused' }
  | { readonly kind: 'read'; readonly items: readonly ReadItem[] }
  | { readonly kind: 'list'; readonly items: readonly ListedEntry[] }
  | { readonly kind: 'saved'; readonly name: string }
  | { readonly kind: 'signed-in'; readonly code: string }
  /* The link itself stays on the provider's page (AP-7.3). */
  | { readonly kind: 'link-made' }
  /* Whom the computer may trust from now on. */
  | { readonly kind: 'terminal'; readonly account: string; readonly device: string; readonly key: string };

const encode = (message: unknown): Bytes => new TextEncoder().encode(JSON.stringify(message));

/* `undefined` for anything of another shape; nothing of it is repeated back. */
const decode = <T, R>(schema: z.ZodType<T>, body: Bytes, use: (message: T) => R): R | undefined => {
  try {
    const parsed = schema.safeParse(JSON.parse(new TextDecoder().decode(body)));
    return parsed.success ? use(parsed.data) : undefined;
  } catch {
    return undefined;
  }
};

export const encodeAsk = (message: Ask): Bytes =>
  encode(message.action === 'save' ? { ...message, entry: fieldsOf(message.entry) } : message);

export const decodeAsk = (body: Bytes): Ask | undefined =>
  decode(ask, body, (message) => (message.action === 'save' ? { ...message, entry: entryOf(message.entry) } : message));

export const encodeAnswer = (message: Answer): Bytes =>
  encode(
    message.kind === 'read'
      ? { ...message, items: message.items.map((item) => ('entry' in item ? { ...item, entry: fieldsOf(item.entry) } : item)) }
      : message,
  );

export const decodeAnswer = (body: Bytes): Answer | undefined =>
  decode(answer, body, (message) =>
    message.kind === 'read'
      ? { ...message, items: message.items.map((item) => ('entry' in item ? { ...item, entry: entryOf(item.entry) } : item)) }
      : message,
  );
