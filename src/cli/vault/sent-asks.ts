import { z } from 'zod';
import type { Ask } from '../../features/vault/approval/approval-messages.ts';
import type { Keychain } from './keychain.ts';

/* Where a value goes: into a folder (one file per entry), a file, or standard output. */
export type Destination =
  | { readonly kind: 'folder'; readonly path: string }
  | { readonly kind: 'file'; readonly path: string }
  | { readonly kind: 'stdout' };

/* What is needed to open the answer later, by another run of the program. The
   names and the reason are not kept: the answer names what was asked. */
export type SentAsk = {
  readonly requestId: string;
  readonly askHash: string;
  readonly action: Ask['action'];
  /* `one`: asked with `get`, so the answer is one value. */
  readonly form: 'one' | 'many';
  readonly names: number;
  readonly sentAt: number;
  /* Only when it was said plainly: a later run may not have a terminal. */
  readonly destination?: Destination | undefined;
  readonly group?: string | undefined;
  /* `terminal` only: this computer trusts an owner already. */
  readonly isPinned?: boolean | undefined;
};

const destination = z.discriminatedUnion('kind', [
  z.object({ kind: z.literal('folder'), path: z.string() }),
  z.object({ kind: z.literal('file'), path: z.string() }),
  z.object({ kind: z.literal('stdout') }),
]);
const stored = z.object({
  requestId: z.string(),
  askHash: z.string(),
  action: z.enum(['read', 'list', 'save', 'sign-in', 'member-link', 'terminal']),
  form: z.enum(['one', 'many']),
  names: z.number(),
  sentAt: z.number(),
  destination: destination.optional(),
  group: z.string().optional(),
  isPinned: z.boolean().optional(),
});
const ids = z.array(z.string());

const MOST = 40;

/* One item for each, as an item of the Windows store holds 2,560 bytes only. */
const nameOf = (site: string, requestId: string): string => `ask ${site} ${requestId}`;
const listOf = (site: string): string => `asks ${site}`;

const readIds = async (keychain: Keychain, site: string): Promise<readonly string[]> => {
  const text = await keychain.get(listOf(site));
  return text === undefined ? [] : ids.parse(JSON.parse(text));
};

export const keepAsk = (keychain: Keychain, site: string, ask: SentAsk): Promise<void> =>
  keychain.exclusive(async () => {
    await keychain.set(nameOf(site, ask.requestId), JSON.stringify(ask));
    const all = [...(await readIds(keychain, site)), ask.requestId];
    for (const old of all.slice(0, -MOST)) {
      await keychain.remove(nameOf(site, old));
    }
    await keychain.set(listOf(site), JSON.stringify(all.slice(-MOST)));
  });

export const forgetAsk = (keychain: Keychain, site: string, requestId: string): Promise<void> =>
  keychain.exclusive(async () => {
    const left = (await readIds(keychain, site)).filter((id) => id !== requestId);
    await keychain.set(listOf(site), JSON.stringify(left));
    await keychain.remove(nameOf(site, requestId));
  });

export const findAsk = async (keychain: Keychain, site: string, requestId: string): Promise<SentAsk | undefined> => {
  const text = await keychain.get(nameOf(site, requestId));
  return text === undefined ? undefined : stored.parse(JSON.parse(text));
};

export const listAsks = async (keychain: Keychain, site: string): Promise<readonly SentAsk[]> => {
  const found = await Promise.all((await readIds(keychain, site)).map((id) => findAsk(keychain, site, id)));
  return found.filter((ask) => ask !== undefined);
};
