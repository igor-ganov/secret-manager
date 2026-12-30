import { MAX_NAME, MAX_NAMES, MAX_PROGRAM, MAX_REASON, type Ask } from '../../features/vault/approval/approval-messages.ts';
import { DEFAULT_HOURS, isCodeChallenge, isPermission, isRequestId, isServiceAddress, MAX_HOURS, MAX_PERMISSIONS, MAX_SERVICES } from '../../features/vault/approval/service-address.ts';
import { isHex32, isTerminalId } from '../../features/vault/approval/terminal-ids.ts';
import { isOneLine } from '../../features/vault/approval/is-one-line.ts';
import type { VaultEntry } from '../../features/vault/client/vault-entry.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { askOwner, collectAnswer, NOT_CONNECTED } from './ask-owner.ts';
import { loadLink } from './computer-link.ts';
import type { VaultArgs } from './parse-vault-args.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import { findAsk, forgetAsk, listAsks, type Destination, type SentAsk } from './sent-asks.ts';
import { tableRow } from './table-row.ts';
import { withRetries } from './wait-for-owner.ts';

const NO_REASON = failed('Say why: --why <text>. The owner reads it before answering.', EXIT.usage);
const TOO_LONG = failed(
  `At most ${MAX_NAMES} names of ${MAX_NAME} characters, ${MAX_REASON} characters of a reason and ${MAX_PROGRAM} of a program name.`,
  EXIT.usage,
);
const NOT_ONE_LINE = failed('The reason and the program name are one line each, without hidden marks: the phone would show them in another way.', EXIT.usage);
const NO_PLACE = failed('Say where the values go: --out <path>, or --stdout for a single one. They are never shown unasked.', EXIT.usage);
const UNFIT_SIGN_IN = failed(
  `Name up to ${MAX_SERVICES} services by their https addresses, or a --permission; give the S256 challenge of the program (--challenge), the id of its request at the provider (--request), and at most ${MAX_HOURS} --hours.`,
  EXIT.usage,
);
const UNFIT_LINK = failed('Give the id of the request at the provider (--request), and nothing else: the phone asks the provider whose link it is.', EXIT.usage);
const UNFIT_TERMINAL = failed('For the program of the terminal: --computer <id>, --key and --login as 64 hexadecimal digits, --pinned the same if it trusts an owner already.', EXIT.usage);
const FILE_EXISTS = failed('That file exists already; nobody was asked.', EXIT.rejected);
const NO_FOLDER = failed('That folder cannot be made; nobody was asked.', EXIT.rejected);
const UNKNOWN = failed('This computer has no such request. Those it has: secret vault answer', EXIT.rejected);

type Who = Pick<Ask, 'program' | 'reason' | 'askedAt'>;

const whoOf = ({ now }: VaultCommandContext, { options }: VaultArgs): Who | Outcome => {
  const reason = options.why?.trim() ?? '';
  const program = options.as?.trim() || 'Console';
  if (reason === '') {
    return NO_REASON;
  }
  if (![reason, program].every(isOneLine)) {
    return NOT_ONE_LINE;
  }
  return reason.length > MAX_REASON || program.length > MAX_PROGRAM ? TOO_LONG : { reason, program, askedAt: now() };
};

const isOutcome = (value: Who | Outcome): value is Outcome => 'kind' in value;

const withWho = async (context: VaultCommandContext, args: VaultArgs, use: (who: Who) => Promise<Outcome>): Promise<Outcome> => {
  const who = whoOf(context, args);
  return isOutcome(who) ? who : use(who);
};

const destinationOf = ({ resolvePath }: VaultCommandContext, { options: { out }, flags }: VaultArgs, form: SentAsk['form']): Destination | undefined => {
  if (out !== undefined) {
    return { kind: form === 'one' ? 'file' : 'folder', path: resolvePath(out) };
  }
  return flags.has('stdout') ? { kind: 'stdout' } : undefined;
};

/* A person at the terminal who asks for one value wants to see it (V-4.3). */
const terminalOf = ({ stdoutIsTerminal }: VaultCommandContext, form: SentAsk['form']): Destination | undefined =>
  form === 'one' && stdoutIsTerminal ? { kind: 'stdout' } : undefined;

/* Before the owner is bothered: an answer must have somewhere to go. */
const refusalOfPlace = async ({ readFile, makeFolder }: VaultCommandContext, to: Destination | undefined, noWait: boolean): Promise<Outcome | undefined> => {
  switch (to?.kind) {
    case undefined:
      return noWait ? undefined : NO_PLACE;
    case 'file':
      return (await readFile(to.path)) === undefined ? undefined : FILE_EXISTS;
    case 'folder':
      return (await makeFolder(to.path)) ? undefined : NO_FOLDER;
    case 'stdout':
      return undefined;
  }
};

/* `form`: `one` for `get`, whose --out is a file and not a folder. */
export const requestRead = (context: VaultCommandContext, args: VaultArgs, form: SentAsk['form']): Promise<Outcome> =>
  withWho(context, args, async (who) => {
    const names = [...new Set(args.names)];
    const noWait = args.flags.has('no-wait');
    const given = destinationOf(context, args, form);
    if (names.length > MAX_NAMES || names.some((name) => name.length > MAX_NAME)) {
      return TOO_LONG;
    }
    if (given?.kind === 'stdout' && names.length > 1) {
      return NO_PLACE;
    }
    const otherwise = terminalOf(context, form);
    const refusal = await refusalOfPlace(context, given ?? otherwise, noWait);
    return refusal ?? askOwner(context, { ...who, action: 'read', names }, { form, destination: given, otherwise, noWait });
  });

export const requestList = (context: VaultCommandContext, args: VaultArgs): Promise<Outcome> =>
  withWho(context, args, (who) =>
    askOwner(context, { ...who, action: 'list' }, { form: 'many', group: args.options.group, noWait: args.flags.has('no-wait') }),
  );

/* `read` gets the value only after the reason has been checked. */
export const requestSave = (context: VaultCommandContext, args: VaultArgs, read: () => Promise<VaultEntry | Outcome>): Promise<Outcome> =>
  withWho(context, args, async (who) => {
    if ((await loadLink(context.keychain, context.site)) === undefined) {
      return NOT_CONNECTED;
    }
    if (args.names.some((name) => name.length > MAX_NAME)) {
      return TOO_LONG;
    }
    const entry = await read();
    return 'value' in entry ? askOwner(context, { ...who, action: 'save', entry }, { form: 'one', noWait: args.flags.has('no-wait') }) : entry;
  });

type Wanted = Pick<Extract<Ask, { action: 'sign-in' }>, 'codeChallenge' | 'resources' | 'permissions' | 'hours' | 'request' | 'machine'>;

/* `undefined` for what the phone would not take either (AP-6.2). */
const wantedOf = ({ names, options }: VaultArgs): Wanted | undefined => {
  const resources = [...new Set(names)];
  const permissions = [...new Set(options.permission?.split(',') ?? [])];
  const { challenge: codeChallenge = '', request = '', machine } = options;
  const hours = /^\d{1,3}$/.test(options.hours ?? String(DEFAULT_HOURS)) ? Number(options.hours ?? DEFAULT_HOURS) : 0;
  const isFit =
    resources.length + permissions.length > 0 &&
    resources.length <= MAX_SERVICES &&
    resources.every(isServiceAddress) &&
    permissions.length <= MAX_PERMISSIONS &&
    permissions.every(isPermission) &&
    hours >= 1 &&
    hours <= MAX_HOURS &&
    isRequestId(request) &&
    [codeChallenge, machine ?? codeChallenge].every(isCodeChallenge);
  return isFit ? { codeChallenge, resources, permissions, hours, request, ...(machine === undefined ? {} : { machine }) } : undefined;
};

/* The program keeps what the challenge was made of; the code is useless without it (AP-6.1). */
export const requestSignIn = (context: VaultCommandContext, args: VaultArgs): Promise<Outcome> =>
  withWho(context, args, async (who) => {
    const wanted = wantedOf(args);
    const noWait = args.flags.has('no-wait');
    const destination = destinationOf(context, args, 'one');
    if (wanted === undefined) {
      return UNFIT_SIGN_IN;
    }
    const refusal = await refusalOfPlace(context, destination, noWait);
    return refusal ?? askOwner(context, { ...who, action: 'sign-in', ...wanted }, { form: 'one', destination, noWait });
  });

/* The link never comes here: the answer only says that the owner has made it (AP-7.3). */
export const requestMemberLink = (context: VaultCommandContext, args: VaultArgs): Promise<Outcome> =>
  withWho(context, args, async (who) => {
    const { request = '' } = args.options;
    return args.names.length > 0 || !isRequestId(request)
      ? UNFIT_LINK
      : askOwner(context, { ...who, action: 'member-link', request }, { form: 'one', noWait: args.flags.has('no-wait') });
  });

type Computer = Pick<Extract<Ask, { action: 'terminal' }>, 'computer' | 'key' | 'login' | 'pinned'>;

const computerOf = ({ names, options }: VaultArgs): Computer | undefined => {
  const { computer = '', key = '', login = '', pinned } = options;
  const isFit = names.length === 0 && isTerminalId(computer) && [key, login, pinned ?? key].every(isHex32);
  return isFit ? { computer, key, login, ...(pinned === undefined ? {} : { pinned }) } : undefined;
};

/* The owner has one request of this kind before him, the latest (AP-9.3). */
const takeBackOlder = async (context: VaultCommandContext): Promise<void> => {
  const { approvals, keychain, site } = context;
  for (const { requestId, action } of await listAsks(keychain, site)) {
    if (action === 'terminal') {
      await withRetries(context, () => approvals.closeAsk(requestId));
      await forgetAsk(keychain, site, requestId);
    }
  }
};

export const requestTerminal = (context: VaultCommandContext, args: VaultArgs): Promise<Outcome> =>
  withWho(context, args, async (who) => {
    const computer = computerOf(args);
    if (computer === undefined) {
      return UNFIT_TERMINAL;
    }
    await takeBackOlder(context);
    return askOwner(context, { ...who, action: 'terminal', ...computer }, { form: 'one', noWait: args.flags.has('no-wait') });
  });

const showWaiting = async ({ approvals, keychain, site, print }: VaultCommandContext): Promise<Outcome> => {
  for (const { requestId, action, sentAt } of await listAsks(keychain, site)) {
    const found = await approvals.findAsk(requestId);
    if (found === undefined || found.state === 'ended') {
      await forgetAsk(keychain, site, requestId);
    } else {
      print(tableRow([requestId, action, found.state, new Date(sentAt).toISOString()]));
    }
  }
  return succeeded;
};

export const collect = async (context: VaultCommandContext, args: VaultArgs): Promise<Outcome> => {
  const [requestId] = args.names;
  if (requestId === undefined) {
    return showWaiting(context);
  }
  const ask = await findAsk(context.keychain, context.site, requestId);
  const link = await loadLink(context.keychain, context.site);
  if (ask === undefined || link === undefined) {
    return ask === undefined ? UNKNOWN : NOT_CONNECTED;
  }
  const unasked = ask.action === 'sign-in' || ask.action === 'member-link' || ask.action === 'terminal' ? undefined : terminalOf(context, ask.form);
  const destination = destinationOf(context, args, ask.form) ?? ask.destination ?? unasked;
  if ((ask.action === 'read' || ask.action === 'sign-in') && destination === undefined) {
    return NO_PLACE;
  }
  return destination?.kind === 'stdout' && ask.names > 1
    ? NO_PLACE
    : collectAnswer(context, link, ask, { noWait: args.flags.has('no-wait'), destination });
};

export const withdraw = async (context: VaultCommandContext, requestId: string): Promise<Outcome> => {
  const { approvals, keychain, site } = context;
  if ((await findAsk(keychain, site, requestId)) === undefined) {
    return UNKNOWN;
  }
  await withRetries(context, () => approvals.closeAsk(requestId));
  await forgetAsk(keychain, site, requestId);
  return succeeded;
};
