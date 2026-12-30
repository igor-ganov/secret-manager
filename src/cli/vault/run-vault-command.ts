import { randomBase64url } from '../../features/crypto/base64url.ts';
import { createVaultClient, type EntryEdit, type UpdateOutcome } from '../../features/vault/client/create-vault-client.ts';
import type { OpenedEntry, VaultRefusal } from '../../features/vault/client/open-remote-vault.ts';
import { ENTRY_KINDS, type VaultEntry } from '../../features/vault/client/vault-entry.ts';
import type { ApprovalTransport } from '../../features/vault/client/approval-transport.ts';
import type { RemoteVault, VaultTransport } from '../../features/vault/client/vault-transport.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { cancelConnecting, connectComputer } from './connect-computer.ts';
import { loadLink } from './computer-link.ts';
import { holdsVaultKey, loadDevice, seenOf, unlockWith, type ConsoleDevice } from './console-device.ts';
import { NOT_CONNECTED } from './ask-owner.ts';
import { approveDevice, requestsOf } from './approve-device.ts';
import { createVault, createVaultForPhone } from './create-vault.ts';
import { encodeExport, openExport } from './export-vault.ts';
import { giveUpKey } from './give-up-key.ts';
import { importEntries, MAX_VALUE } from './import-entries.ts';
import { parseImportPlan } from './import-plan.ts';
import type { Keychain } from './keychain.ts';
import { WRONG_PAPER, recoverVault } from './recover-vault.ts';
import { pairDevice } from './pair-device.ts';
import { parseVaultArgs, type VaultArgs } from './parse-vault-args.ts';
import { collect, requestList, requestRead, requestMemberLink, requestSave, requestSignIn, requestTerminal, withdraw } from './request-actions.ts';
import { tableRow } from './table-row.ts';

type Bytes = Uint8Array<ArrayBuffer>;

export type VaultCommandContext = {
  readonly transport: VaultTransport;
  readonly approvals: ApprovalTransport;
  readonly site: string;
  readonly keychain: Keychain;
  readonly deviceLabel: string;
  /* What the owner calls this computer, as far as it knows. */
  readonly computerName: () => Promise<string>;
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
  /* `false` when there is something else in its place. */
  readonly makeFolder: (path: string) => Promise<boolean>;
  /* A relative path means another file for a later run. */
  readonly resolvePath: (path: string) => string;
  readonly wait: (ms: number) => Promise<void>;
  readonly now: () => number;
};

type Client = ReturnType<typeof createVaultClient>;
type Action = (context: VaultCommandContext, args: VaultArgs) => Promise<Outcome>;

export const VAULT_USAGE = `Usage:
  vault login | logout
  vault connect [--name <name>] [--no-wait | --cancel]
  vault ask <name>... --why <text> [--as <program>] (--out <folder> | --stdout) [--no-wait]
  vault ask --list --why <text> [--as <program>] [--no-wait]
  vault save <name> --why <text> [--as <program>] [--file <file> | --stdin] [--about <text>] [--group <group>] [--login <login>] [--address <url>] [--expires <date>] [--kind ${ENTRY_KINDS.join('|')}] [--no-wait]
  vault sign-in [<service>...] [--permission <name>,...] [--hours <1-168>] --challenge <S256> --request <id> [--machine <hash>] --why <text> [--as <program>] (--out <file> | --stdout) [--no-wait]
  vault member-link --request <id> --why <text> [--as <program>] [--no-wait]
  vault terminal --computer <id> --key <hex> --login <hex> [--pinned <hex>] --why <text> [--as <program>] [--no-wait]
  vault answer [<request>] [--out <path> | --stdout] [--no-wait]
  vault withdraw <request>
  vault get <name> --why <text> [--out <file> | --stdout] [--no-wait]
  vault list --why <text> [--group <group>] [--no-wait]
  vault set <name> --why <text> ... (as save)
  vault devices
  vault open-export <file> [<name> --out <file> | <name> --stdout]
The owner answers every request on the phone. Exit codes: 0 granted, 1 failed, 2 not signed in or not connected, 3 refused,
4 still waiting, 5 granted in part, 6 ended without an answer, 64 wrong use.
A value is never an argument: it is typed hidden, or read from a file or standard input.

On a computer that holds the vault key itself, get, list and set need no --why, and there are also:
  vault give-up-key [--no-wait]
  vault describe <name> [--about <text>] [--group <group>] [--login <login>] [--address <url>] [--expires <date>]
  vault rm <name>
  vault import <plan> --vault <vault named in the plan>
  vault export <file>
Only for the day no phone is left:
  vault create [--recovery-on-phone] --holds-vault-key
  vault recover --holds-vault-key
  vault approve [<fingerprint>] --holds-vault-key
  vault pair --holds-vault-key`;

const usage = failed(VAULT_USAGE, EXIT.usage);

const REFUSALS: Readonly<Record<VaultRefusal['kind'] | 'busy', string>> = {
  'no-vault': 'There is no vault yet.',
  unreadable: 'The vault cannot be opened with the key of this computer.',
  'rolled-back': 'Refused: the server shows an older state than this computer has already seen.',
  tampered: 'Refused: the entries on the server do not match the sealed list.',
  busy: 'Other devices keep changing the vault. Try again.',
};

const outcomeOf = ({ kind }: UpdateOutcome): Outcome => (kind === 'ok' ? succeeded : failed(REFUSALS[kind], EXIT.rejected));

type Unlocked = { readonly device: ConsoleDevice; readonly vaultKey: CryptoKey; readonly remote: RemoteVault; readonly client: Client };

const ONLY_WITH_KEY = failed('This computer holds no vault key, so it cannot do this. Do it on the phone.', EXIT.rejected);

/* A computer that can only ask; also one that has not given its old key up yet. */
const isLinked = async ({ keychain, site }: VaultCommandContext): Promise<boolean> => (await loadLink(keychain, site)) !== undefined;

const withVault = async (context: VaultCommandContext, use: (unlocked: Unlocked) => Promise<Outcome>): Promise<Outcome> => {
  const { transport, keychain, site } = context;
  const device = await loadDevice(keychain, site);
  const remote = await transport.load();
  if (remote === undefined) {
    return failed(REFUSALS['no-vault'], EXIT.rejected);
  }
  const vaultKey = device === undefined ? undefined : await unlockWith(device, remote);
  if (device === undefined || vaultKey === undefined) {
    return (await isLinked(context)) ? ONLY_WITH_KEY : NOT_CONNECTED;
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
const FILE_EXISTS = failed('That file exists already; nothing was written.', EXIT.rejected);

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
    if (!found || outcome.kind !== 'ok') {
      return found ? outcomeOf(outcome) : NO_SUCH;
    }
    /* Loaded again: a server that kept nothing shows an older state. */
    const after = await client.open();
    return after.kind === 'ok' ? succeeded : failed(REFUSALS[after.kind], EXIT.rejected);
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
  tableRow([entry.group === '' ? '-' : entry.group, entry.name, entry.kind, entry.login ?? '', entry.description]);

const list: Action = async (context, args) => {
  const { names, options } = args;
  if (names.length > 0) {
    return usage;
  }
  return (await isLinked(context))
    ? requestList(context, args)
    : withEntries(context, async (entries) => {
        entries
          .filter(({ entry }) => options.group === undefined || entry.group === options.group)
          .map(rowOf)
          .sort()
          .forEach(context.print);
        return succeeded;
      });
};

type Target = { readonly out: string | undefined; readonly stdout: boolean };

const targetOf = ({ options: { out }, flags }: VaultArgs): Target => ({ out, stdout: flags.has('stdout') });

/* `undefined` when the value may be handed over there (V-4.3). */
const refusalOf = ({ stdoutIsTerminal }: VaultCommandContext, { out, stdout }: Target): Outcome | undefined => {
  if (out !== undefined && stdout) {
    return usage;
  }
  return out === undefined && !stdout && !stdoutIsTerminal
    ? failed('The output is not a terminal, so the value was not printed. Use --out <file> or --stdout.', EXIT.usage)
    : undefined;
};

const handOver = async (context: VaultCommandContext, entries: readonly OpenedEntry[], name: string, { out }: Target): Promise<Outcome> => {
  const value = named(entries, name)?.entry.value;
  if (value === undefined) {
    return NO_SUCH;
  }
  if (out !== undefined) {
    return (await context.writeNewFile(out, value)) ? succeeded : FILE_EXISTS;
  }
  await context.writeOut(value);
  return succeeded;
};

const get: Action = async (context, args) => {
  const [name, ...more] = args.names;
  const target = targetOf(args);
  if (name === undefined || more.length > 0 || (target.out !== undefined && target.stdout)) {
    return usage;
  }
  const refusal = refusalOf(context, target);
  return (await isLinked(context)) && (refusal === undefined || args.flags.has('no-wait'))
    ? requestRead(context, args, 'one')
    : (refusal ?? withEntries(context, (entries) => handOver(context, entries, name, target)));
};

/* Fetched again and opened: only what comes back whole is called saved. */
const confirmSaved = (context: VaultCommandContext, name: string, value: Bytes): Promise<Outcome> =>
  withEntries(context, async (entries) => {
    const kept = named(entries, name)?.entry.value;
    return kept !== undefined && Buffer.from(kept).equals(value)
      ? succeeded
      : failed('The server did not keep the value. It is NOT saved.', EXIT.rejected);
  });

type NewValue = { readonly name: string; readonly value: Bytes; readonly kind: VaultEntry['kind'] | undefined; readonly fresh: Omit<VaultEntry, 'value'> };

const isWrongSet = ({ names, options, flags }: VaultArgs): boolean =>
  names.length !== 1 || (options.kind !== undefined && kindOf(options.kind) === undefined) || (options.file !== undefined && flags.has('stdin'));

const newValueOf = async (context: VaultCommandContext, args: VaultArgs): Promise<NewValue | Outcome> => {
  const { names: [name = ''], options } = args;
  const value = await readValue(context, args);
  if (value === undefined || value.byteLength === 0) {
    return failed('There is no value to save.', EXIT.rejected);
  }
  if (value.byteLength > MAX_VALUE) {
    return failed('A value may be at most 1 MiB.', EXIT.rejected);
  }
  const fresh = { name, kind: options.file === undefined ? 'password' : 'file', description: '', group: '' } as const;
  return { name, value, kind: kindOf(options.kind), fresh };
};

/* A field that was not given stays empty; for an entry that is there already
   the phone keeps what it has. */
const save: Action = async (context, args) =>
  isWrongSet(args)
    ? usage
    : requestSave(context, args, async () => {
        const made = await newValueOf(context, args);
        return 'value' in made
          ? { ...made.fresh, ...detailsOf(args), ...(made.kind === undefined ? {} : { kind: made.kind }), value: made.value }
          : made;
      });

const setHere = async (context: VaultCommandContext, args: VaultArgs): Promise<Outcome> => {
  const made = await newValueOf(context, args);
  if (!('value' in made)) {
    return made;
  }
  const { name, value, kind, fresh } = made;
  const entryId = randomBase64url(12);
  const saved = await editNamed(context, name, (existing) => ({
    kind: 'put',
    entryId: existing?.entryId ?? entryId,
    entry: { ...fresh, ...existing?.entry, ...detailsOf(args), ...(kind === undefined ? {} : { kind }), value },
  }));
  return saved.kind === 'ok' ? confirmSaved(context, name, value) : saved;
};

const set: Action = async (context, args) => {
  if (isWrongSet(args)) {
    return usage;
  }
  return (await isLinked(context)) ? save(context, args) : setHere(context, args);
};

const ask: Action = async (context, args) => {
  const { names, options, flags } = args;
  const isList = flags.has('list');
  if (isList === names.length > 0 || (options.out !== undefined && (isList || flags.has('stdout')))) {
    return usage;
  }
  return isList ? requestList(context, args) : requestRead(context, args, 'many');
};

const answer: Action = async (context, args) =>
  args.names.length > 1 || (args.options.out !== undefined && args.flags.has('stdout')) ? usage : collect(context, args);

const takeBack: Action = async (context, { names: [requestId, ...more] }) =>
  requestId === undefined || more.length > 0 ? usage : withdraw(context, requestId);

const connect: Action = async (context, { names, flags, options }) =>
  names.length > 0 || (flags.has('cancel') && flags.has('no-wait'))
    ? usage
    : flags.has('cancel')
      ? cancelConnecting(context)
      : connectComputer(context, { noWait: flags.has('no-wait'), name: options.name });

const giveUp: Action = async (context, { names, flags }) =>
  names.length > 0 ? usage : giveUpKey(context, { noWait: flags.has('no-wait') });

const RECOVERY_NAME = 'Recovery key';
const RECOVERY_ABOUT = 'Opens the whole vault without any device. Write it on paper, keep it away from the phone and the computer, then delete this entry.';

const saveRecovery = (context: VaultCommandContext) => async (recoveryKey: string): Promise<Outcome> => {
  const value = new TextEncoder().encode(recoveryKey);
  const entryId = randomBase64url(12);
  const saved = await editNamed(context, RECOVERY_NAME, (existing) => ({
    kind: 'put',
    entryId: existing?.entryId ?? entryId,
    entry: { name: RECOVERY_NAME, kind: 'key', group: 'Vault', description: RECOVERY_ABOUT, value },
  }));
  return saved.kind === 'ok' ? confirmSaved(context, RECOVERY_NAME, value) : saved;
};

const create: Action = (context, { flags }) =>
  flags.has('recovery-on-phone') ? createVaultForPhone(context, saveRecovery(context)) : createVault(context);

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
    const report = await importEntries(client, context.readFile, plan.value.entries);
    report.forEach(({ name, result }) => context.print(`${result}\t${name}`));
    plan.value.skipped.forEach(({ name, vault: other }) => context.print(`other-vault ${other}\t${name}`));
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

/* A device that signed in asks to be let in; without a fingerprint the waiting ones are listed. */
const approve: Action = (context, { names }) => {
  const wanted = names.length === 0 ? undefined : names.join('');
  return withVault(context, async ({ device: { vaultId }, vaultKey, remote, client }) => {
        const view = await client.open();
        if (view.kind !== 'ok') {
          return failed(REFUSALS[view.kind], EXIT.rejected);
        }
        if (wanted !== undefined) {
          return approveDevice(context, { vaultId, vaultKey, remote }, wanted);
        }
        (await requestsOf(remote)).forEach(({ fingerprint, request }) => context.print(tableRow([fingerprint, request.label])));
        return succeeded;
      });
};

/* Everybody who can open the vault, then every computer that can only ask. */
const devices: Action = async (context, { names }) => {
  const { transport, approvals, print } = context;
  if (names.length > 0) {
    return usage;
  }
  const remote = await transport.load();
  if (remote === undefined) {
    return failed(REFUSALS['no-vault'], EXIT.rejected);
  }
  remote.keys.forEach(({ kind, label, keyId }) => print(tableRow([kind, label, keyId])));
  (await approvals.listClients()).forEach(({ label, clientId, connectedAt }) =>
    print(tableRow([connectedAt > 0 ? 'computer' : 'computer (waiting)', label, clientId])),
  );
  return succeeded;
};

const exportAll: Action = async (context, { names: [path, ...more] }) =>
  path === undefined || more.length > 0
    ? usage
    : withVault(context, async ({ remote, client }) => {
        const view = await client.open();
        if (view.kind !== 'ok') {
          return failed(REFUSALS[view.kind], EXIT.rejected);
        }
        /* Proved with the paper before it is written: this copy is for the day nothing else is left. */
        const content = encodeExport(remote);
        if ((await openExport(context, content))?.length !== view.entries.length) {
          return failed(`${WRONG_PAPER} No file was written.`, EXIT.auth);
        }
        return (await context.writeNewFile(path, content)) ? succeeded : FILE_EXISTS;
      });

const openExported: Action = async (context, args) => {
  const [path, name, ...more] = args.names;
  const target = targetOf(args);
  if (path === undefined || more.length > 0) {
    return usage;
  }
  const refusal = name === undefined ? undefined : refusalOf(context, target);
  if (refusal !== undefined) {
    return refusal;
  }
  const content = await context.readFile(path);
  if (content === undefined) {
    return failed('The export file is not there.', EXIT.usage);
  }
  const entries = await openExport(context, content);
  if (entries === undefined) {
    return failed(WRONG_PAPER, EXIT.auth);
  }
  if (name !== undefined) {
    return handOver(context, entries, name, target);
  }
  entries.map(rowOf).sort().forEach(context.print);
  return succeeded;
};

const ACTIONS = new Map<string, Action>([
  ['connect', connect],
  ['ask', ask],
  ['answer', answer],
  ['save', save],
  ['sign-in', requestSignIn],
  ['member-link', requestMemberLink],
  ['terminal', requestTerminal],
  ['withdraw', takeBack],
  ['give-up-key', giveUp],
  ['create', create],
  ['recover', (context) => recoverVault(context)],
  ['approve', approve],
  ['pair', pair],
  ['devices', devices],
  ['list', list],
  ['get', get],
  ['set', set],
  ['describe', describe],
  ['rm', remove],
  ['import', importPlan],
  ['export', exportAll],
  ['open-export', openExported],
]);

/* They give this computer the vault key, or hand it on (AP-5.1). */
const HOLDING: ReadonlySet<string> = new Set(['create', 'recover', 'approve', 'pair']);
const NOT_HERE = failed(
  'This makes a computer hold the key of the whole vault, or uses such a key. To connect this computer: secret vault connect. If no phone is left, repeat with --holds-vault-key.',
  EXIT.usage,
);
const HOLDS_KEY = 'This computer holds the key of the whole vault: every program on it can read everything. To change that: secret vault give-up-key';

const perform = (name: string, action: Action, context: VaultCommandContext, args: VaultArgs): Promise<Outcome> =>
  HOLDING.has(name) && !args.flags.has('holds-vault-key') ? Promise.resolve(NOT_HERE) : action(context, args);

export const runVaultCommand = async (context: VaultCommandContext, words: readonly string[]): Promise<number> => {
  const [name = '', ...rest] = words;
  const action = ACTIONS.get(name);
  const args = parseVaultArgs(rest);
  if (await holdsVaultKey(context.keychain, context.site)) {
    context.printError(HOLDS_KEY);
  }
  const outcome = action === undefined || args === undefined ? usage : await perform(name, action, context, args);
  if (outcome.kind === 'ok') {
    return EXIT.ok;
  }
  context.printError(outcome.message);
  return outcome.code;
};
