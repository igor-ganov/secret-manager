import { randomBase64url } from '../../features/crypto/base64url.ts';
import { createVaultClient, type EntryEdit, type UpdateOutcome } from '../../features/vault/client/create-vault-client.ts';
import type { OpenedEntry, VaultRefusal } from '../../features/vault/client/open-remote-vault.ts';
import { ENTRY_KINDS, type VaultEntry } from '../../features/vault/client/vault-entry.ts';
import type { RemoteVault, VaultTransport } from '../../features/vault/client/vault-transport.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { loadDevice, seenOf, unlockWith, type ConsoleDevice } from './console-device.ts';
import { createVault } from './create-vault.ts';
import { importEntries, MAX_VALUE } from './import-entries.ts';
import { parseImportPlan } from './import-plan.ts';
import type { Keychain } from './keychain.ts';
import { pairDevice } from './pair-device.ts';
import { parseVaultArgs, type VaultArgs } from './parse-vault-args.ts';

type Bytes = Uint8Array<ArrayBuffer>;

export type VaultCommandContext = {
  readonly transport: VaultTransport;
  readonly site: string;
  readonly keychain: Keychain;
  readonly deviceLabel: string;
  readonly stdoutIsTerminal: boolean;
  readonly print: (text: string) => void;
  readonly printError: (text: string) => void;
  readonly writeOut: (value: Bytes) => Promise<void>;
  readonly ask: (prompt: string) => Promise<string | undefined>;
  readonly askHidden: (prompt: string) => Promise<string | undefined>;
  readonly readStdin: () => Promise<Bytes>;
  /* `undefined` for a file that is not there. */
  readonly readFile: (path: string) => Promise<Bytes | undefined>;
  /* `false` when there is a file already; it is never overwritten. */
  readonly writeNewFile: (path: string, value: Bytes) => Promise<boolean>;
  readonly wait: (ms: number) => Promise<void>;
};

type Client = ReturnType<typeof createVaultClient>;
type Action = (context: VaultCommandContext, args: VaultArgs) => Promise<Outcome>;

export const VAULT_USAGE = `Usage:
  vault login | logout
  vault create
  vault pair
  vault devices
  vault list [--group <group>]
  vault get <name> [--out <file> | --stdout]
  vault set <name> [--file <file> | --stdin] [--about <text>] [--group <group>] [--login <login>] [--address <url>] [--expires <date>] [--kind ${ENTRY_KINDS.join('|')}]
  vault describe <name> [--about <text>] [--group <group>] [--login <login>] [--address <url>] [--expires <date>]
  vault rm <name>
  vault import <plan> --vault <vault named in the plan>
A value is never an argument: it is typed hidden, or read from a file or standard input.`;

const usage = failed(VAULT_USAGE, EXIT.usage);

const REFUSALS: Readonly<Record<VaultRefusal['kind'] | 'busy', string>> = {
  'no-vault': 'There is no vault yet. Run: vault create',
  unreadable: 'The vault cannot be opened with the key of this computer.',
  'rolled-back': 'Refused: the server shows an older state than this computer has already seen.',
  tampered: 'Refused: the entries on the server do not match the sealed list.',
  busy: 'Other devices keep changing the vault. Try again.',
};

const outcomeOf = ({ kind }: UpdateOutcome): Outcome => (kind === 'ok' ? succeeded : failed(REFUSALS[kind], EXIT.rejected));

type Unlocked = { readonly device: ConsoleDevice; readonly vaultKey: CryptoKey; readonly remote: RemoteVault; readonly client: Client };

const withVault = async (context: VaultCommandContext, use: (unlocked: Unlocked) => Promise<Outcome>): Promise<Outcome> => {
  const { transport, keychain, site } = context;
  const device = await loadDevice(keychain, site);
  const remote = await transport.load();
  if (remote === undefined) {
    return failed(REFUSALS['no-vault'], EXIT.rejected);
  }
  const vaultKey = device === undefined ? undefined : await unlockWith(device, remote);
  if (device === undefined || vaultKey === undefined) {
    return failed('This computer is not connected to the vault.', EXIT.auth);
  }
  const client = createVaultClient({ transport, vaultKey, vaultId: device.vaultId, seen: seenOf(keychain, site, device) });
  return use({ device, vaultKey, remote, client });
};

const withClient = (context: VaultCommandContext, use: (client: Client) => Promise<Outcome>): Promise<Outcome> =>
  withVault(context, ({ client }) => use(client));

const named = (entries: readonly OpenedEntry[], name: string): OpenedEntry | undefined =>
  entries.find(({ entry }) => entry.name === name);

const withEntries = (context: VaultCommandContext, use: (entries: readonly OpenedEntry[]) => Promise<Outcome>): Promise<Outcome> =>
  withClient(context, async (client) => {
    const view = await client.open();
    return view.kind === 'ok' ? use(view.entries) : failed(REFUSALS[view.kind], EXIT.rejected);
  });

const NO_SUCH = failed('There is no entry with this name.', EXIT.rejected);

/* The change is planned again when another device was faster. */
const editNamed = (
  context: VaultCommandContext,
  name: string,
  plan: (existing: OpenedEntry | undefined) => EntryEdit | undefined,
): Promise<Outcome> =>
  withClient(context, async (client) => {
    let found = true;
    const outcome = await client.update((entries) => {
      const edit = plan(named(entries, name));
      found = edit !== undefined;
      return edit === undefined ? [] : [edit];
    });
    return found ? outcomeOf(outcome) : NO_SUCH;
  });

const kindOf = (text: string | undefined): VaultEntry['kind'] | undefined => ENTRY_KINDS.find((kind) => kind === text);

const detailsOf = ({ options }: VaultArgs) => ({
  ...(options.about === undefined ? {} : { description: options.about }),
  ...(options.group === undefined ? {} : { group: options.group }),
  ...(options.login === undefined ? {} : { login: options.login }),
  ...(options.address === undefined ? {} : { address: options.address }),
  ...(options.expires === undefined ? {} : { expires: options.expires }),
});

const withoutLastNewline = (value: Bytes): Bytes => {
  const end = value.at(-1) === 10 ? (value.at(-2) === 13 ? -2 : -1) : undefined;
  return value.slice(0, end);
};

const readValue = async (context: VaultCommandContext, { options, flags }: VaultArgs): Promise<Bytes | undefined> => {
  if (options.file !== undefined) {
    return context.readFile(options.file);
  }
  if (flags.has('stdin')) {
    return withoutLastNewline(await context.readStdin());
  }
  const typed = await context.askHidden('Value: ');
  return typed === undefined || typed === '' ? undefined : new TextEncoder().encode(typed);
};

const rowOf = ({ entry }: OpenedEntry): string =>
  [entry.group === '' ? '-' : entry.group, entry.name, entry.kind, entry.login ?? '', entry.description].join('\t');

const list: Action = (context, { names, options }) =>
  names.length > 0
    ? Promise.resolve(usage)
    : withEntries(context, async (entries) => {
        entries
          .filter(({ entry }) => options.group === undefined || entry.group === options.group)
          .map(rowOf)
          .sort()
          .forEach(context.print);
        return succeeded;
      });

const get: Action = async (context, { names: [name, ...more], options: { out }, flags }) => {
  if (name === undefined || more.length > 0 || (out !== undefined && flags.has('stdout'))) {
    return usage;
  }
  if (out === undefined && !flags.has('stdout') && !context.stdoutIsTerminal) {
    return failed('The output is not a terminal, so the value was not printed. Use --out <file> or --stdout.', EXIT.usage);
  }
  return withEntries(context, async (entries) => {
    const value = named(entries, name)?.entry.value;
    if (value === undefined) {
      return NO_SUCH;
    }
    if (out !== undefined) {
      return (await context.writeNewFile(out, value)) ? succeeded : failed('That file exists already; nothing was written.', EXIT.rejected);
    }
    await context.writeOut(value);
    return succeeded;
  });
};

const set: Action = async (context, args) => {
  const { names, options, flags } = args;
  const [name] = names;
  const kind = kindOf(options.kind);
  if (name === undefined || names.length > 1 || (options.kind !== undefined && kind === undefined) || (options.file !== undefined && flags.has('stdin'))) {
    return usage;
  }
  const value = await readValue(context, args);
  if (value === undefined) {
    return failed('There is no value to save.', EXIT.rejected);
  }
  if (value.byteLength > MAX_VALUE) {
    return failed('A value may be at most 1 MiB.', EXIT.rejected);
  }
  const fresh = { name, kind: options.file === undefined ? 'password' : 'file', description: '', group: '' } as const;
  const entryId = randomBase64url(12);
  return editNamed(context, name, (existing) => ({
    kind: 'put',
    entryId: existing?.entryId ?? entryId,
    entry: { ...fresh, ...existing?.entry, ...detailsOf(args), ...(kind === undefined ? {} : { kind }), value },
  }));
};

const describe: Action = async (context, args) => {
  const [name, ...more] = args.names;
  if (name === undefined || more.length > 0 || Object.keys(detailsOf(args)).length === 0) {
    return usage;
  }
  return editNamed(context, name, (existing) =>
    existing === undefined
      ? undefined
      : { kind: 'put', entryId: existing.entryId, entry: { ...existing.entry, ...detailsOf(args) } },
  );
};

const remove: Action = async (context, { names: [name, ...more] }) =>
  name === undefined || more.length > 0
    ? usage
    : editNamed(context, name, (existing) => (existing === undefined ? undefined : { kind: 'remove', entryId: existing.entryId }));

const importPlan: Action = async (context, { names: [path, ...more], options: { vault } }) => {
  if (path === undefined || more.length > 0 || vault === undefined) {
    return usage;
  }
  const content = await context.readFile(path);
  if (content === undefined) {
    return failed('The plan file is not there.', EXIT.usage);
  }
  const plan = parseImportPlan(new TextDecoder().decode(content), vault);
  if (!plan.ok) {
    return failed(plan.error, EXIT.usage);
  }
  return withClient(context, async (client) => {
    const report = await importEntries(client, context.readFile, plan.value);
    report.forEach(({ name, result }) => context.print(`${result}\t${name}`));
    const missing = report.filter(({ result }) => result !== 'saved' && result !== 'unchanged').length;
    return missing === 0 ? succeeded : failed(`${missing} of ${report.length} entries are not in the vault.`, EXIT.rejected);
  });
};

/* The state is checked before the key is handed on. */
const pair: Action = (context, { names }) =>
  names.length > 0
    ? Promise.resolve(usage)
    : withVault(context, async ({ device: { vaultId }, vaultKey, remote: { keys }, client }) => {
        const view = await client.open();
        return view.kind === 'ok'
          ? pairDevice(context, { vaultId, vaultKey, keys, revision: view.revision })
          : failed(REFUSALS[view.kind], EXIT.rejected);
      });

const devices: Action = (context, { names }) =>
  names.length > 0
    ? Promise.resolve(usage)
    : withVault(context, async ({ remote: { keys } }) => {
        keys.forEach(({ kind, label, keyId }) => context.print([kind, label, keyId].join('\t')));
        return succeeded;
      });

const ACTIONS = new Map<string, Action>([
  ['create', (context) => createVault(context)],
  ['pair', pair],
  ['devices', devices],
  ['list', list],
  ['get', get],
  ['set', set],
  ['describe', describe],
  ['rm', remove],
  ['import', importPlan],
]);

export const runVaultCommand = async (context: VaultCommandContext, words: readonly string[]): Promise<number> => {
  const [name = '', ...rest] = words;
  const action = ACTIONS.get(name);
  const args = parseVaultArgs(rest);
  const outcome = action === undefined || args === undefined ? usage : await action(context, args);
  if (outcome.kind === 'ok') {
    return EXIT.ok;
  }
  context.printError(outcome.message);
  return outcome.code;
};
