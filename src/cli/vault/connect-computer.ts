import { fromBase64url, randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { OPEN_MS } from '../../features/vault/approval/approval-messages.ts';
import { commitTo, CONNECT_NONCE_BYTES, connectCodeOf, shownCode, transcriptOf } from '../../features/vault/crypto/connect-code.ts';
import { createPortableKeyPair, exportDevicePublicKey } from '../../features/vault/crypto/device-wrapping.ts';
import { unwrapMetLink } from '../../features/vault/crypto/met-link.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { loadLink, loadPendingLink, removePendingLink, savePendingLink, type ComputerLink, type PendingLink, type SeenMeeting } from './computer-link.ts';
import { dropLink, dropPending, keepLink, keepMeeting, markSent } from './pending-steps.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import { connectPause, waitForOwner, withRetries } from './wait-for-owner.ts';

const FULL = failed('Too many computers are waiting for an answer. Refuse some on the phone first.', EXIT.rejected);
const NAMED = failed(
  'A connected computer has this name already. Disconnect it on the phone first, or give this one another name: secret vault connect --name <name>',
  EXIT.rejected,
);
const WAITING = failed('The owner has not answered yet.', EXIT.waiting);
const REFUSED = failed('The owner did not let this computer in, or nobody answered for a day. To ask again: secret vault connect', EXIT.refused);
const DEAD = failed(
  'This request was answered twice with different keys, so it was dropped. Either it was opened again on the phone at the same moment, or somebody stands in between. To ask again: secret vault connect',
  EXIT.rejected,
);
const INTRUDER = failed(
  'The answer does not belong to the code shown here: somebody else tried to connect this computer. Nothing was kept. Somebody has your sign-in, or the server is not to be trusted. To ask again: secret vault connect',
  EXIT.rejected,
);
const STOPPED = failed('This connection was dropped or replaced by another run of this command. To ask again: secret vault connect', EXIT.rejected);
const NOT_KEPT = failed("The system's password store did not keep the connection. Run the command again.", EXIT.rejected);

const bytesOf = (text: string): Uint8Array<ArrayBuffer> => {
  try {
    return fromBase64url(text);
  } catch {
    return new Uint8Array();
  }
};

/* The phone shows it as it is, so nothing in it may be invisible. */
const labelOf = (text: string): string => text.replace(/[\p{C}\p{Z}\p{Default_Ignorable_Code_Point}]+/gu, ' ').trim().slice(0, 100).replace(/\p{Cs}$/u, '').trim() || 'Computer';

const isOver = ({ now }: VaultCommandContext, { madeAt }: PendingLink): boolean => now() - madeAt >= OPEN_MS;

const connected = ({ print }: VaultCommandContext, text = 'This computer is connected already.'): Outcome => {
  print(text);
  return succeeded;
};

/* Another run ended this connection: it either kept the link, or dropped the
   request, which may have reached the server only afterwards. */
const endedElsewhere = async (context: VaultCommandContext, { clientId }: PendingLink): Promise<Outcome> => {
  if ((await loadLink(context.keychain, context.site))?.clientId === clientId) {
    return connected(context);
  }
  await context.approvals.removeClient(clientId).catch(() => undefined);
  return STOPPED;
};

/* Its nonce is not used again, and the server need not keep its name. */
const giveUp = async (context: VaultCommandContext, pending: PendingLink, outcome: Outcome): Promise<Outcome> => {
  if ((await dropPending(context, pending.clientId)) === 'gone') {
    return endedElsewhere(context, pending);
  }
  await context.approvals.removeClient(pending.clientId).catch(() => undefined);
  return outcome;
};

/* One pending connection, also when two programs start one at the same time.
   `name`: given by the user; another one than before means another request.
   `undefined`: another run has just connected this computer. */
const pendingLink = async (context: VaultCommandContext, name: string | undefined): Promise<PendingLink | undefined> => {
  const { keychain, site, now, computerName } = context;
  const wanted = name === undefined ? undefined : labelOf(name);
  const { link, old } = await keychain.exclusive(async () => {
    if ((await loadLink(keychain, site)) !== undefined) {
      return { link: undefined, old: undefined };
    }
    const known = await loadPendingLink(keychain, site);
    if (known !== undefined && !isOver(context, known) && (wanted ?? known.label) === known.label) {
      return { link: known, old: undefined };
    }
    const made = {
      clientId: randomBase64url(12),
      label: wanted ?? labelOf(await computerName()),
      pair: await createPortableKeyPair(),
      nonce: randomBase64url(CONNECT_NONCE_BYTES),
      madeAt: now(),
      sent: false,
    };
    await savePendingLink(keychain, site, made);
    return { link: made, old: known };
  });
  if (old !== undefined) {
    await context.approvals.removeClient(old.clientId).catch(() => undefined);
  }
  return link;
};

/* A link that the server still knows. One removed on the phone is forgotten here too. */
const workingLink = async (context: VaultCommandContext): Promise<ComputerLink | undefined> => {
  const { approvals, keychain, site } = context;
  const link = await loadLink(keychain, site);
  if (link === undefined) {
    return undefined;
  }
  if ((await approvals.findLink(link.clientId))?.wrapped) {
    await removePendingLink(keychain, site);
    return link;
  }
  await dropLink(context, link.clientId);
  return undefined;
};

const claimOf = async ({ clientId, label, pair }: PendingLink) => ({ clientId, label, publicKey: toBase64url(await exportDevicePublicKey(pair)) });

const send = async (context: VaultCommandContext, pending: PendingLink): Promise<Outcome | undefined> => {
  const claim = await claimOf(pending);
  const client = { ...claim, commit: await commitTo(claim, pending.nonce) };
  switch (await withRetries(context, () => context.approvals.requestLink(client))) {
    case 'named':
      return (await dropPending(context, pending.clientId)) === 'gone' ? endedElsewhere(context, pending) : NAMED;
    case 'full':
      return FULL;
    /* `taken`: an earlier attempt arrived, only its answer was lost. */
    case 'ok':
    case 'taken':
      return (await markSent(context, pending.clientId)) === 'gone' ? endedElsewhere(context, pending) : undefined;
  }
};

const transcriptAt = async (pending: PendingLink, { vaultId, phoneKey, phoneNonce }: SeenMeeting) =>
  transcriptOf({ vaultId, ...(await claimOf(pending)), phoneKey, phoneNonce, nonce: pending.nonce });

type Met = { readonly met: SeenMeeting; readonly wrapped: string };
type Ended = 'refused' | 'dead' | 'intruder' | 'gone' | 'not-kept';

/* One look at the server, and what follows from it. The nonce goes out for the
   first meeting only, and that one is in the password store before: neither
   another run nor one that was killed in between may answer another meeting. */
const createLook = (context: VaultCommandContext, pending: PendingLink) => {
  const { approvals, print, printError } = context;
  const { clientId } = pending;
  let isShown = false;

  const reveal = async (meeting: SeenMeeting): Promise<SeenMeeting | Ended> => {
    if (meeting.revealed) {
      return meeting;
    }
    await approvals.reveal(clientId, pending.nonce);
    return keepMeeting(context, clientId, { ...meeting, revealed: true });
  };

  const show = async (meeting: SeenMeeting): Promise<void> => {
    if (!isShown) {
      isShown = true;
      print(`Code: ${shownCode(connectCodeOf(await transcriptAt(pending, meeting)))}`);
      printError('Confirm on the phone only if it shows the same code. If it shows another one or none: secret vault connect --cancel');
    }
  };

  return async (): Promise<Met | Ended | undefined> => {
    const found = isOver(context, pending) ? undefined : await approvals.findLink(clientId);
    if (found === undefined) {
      return 'refused';
    }
    const { wrapped, ...seen } = found;
    if (seen.phoneKey === '') {
      return wrapped === '' ? undefined : 'intruder';
    }
    const kept = await keepMeeting(context, clientId, { ...seen, revealed: false });
    const met = typeof kept === 'string' ? kept : await reveal(kept);
    if (typeof met === 'string') {
      return met;
    }
    await show(met);
    return wrapped === '' ? undefined : { met, wrapped };
  };
};

const finish = async (context: VaultCommandContext, pending: PendingLink, { met, wrapped }: Met): Promise<Outcome> => {
  const { clientId, pair } = pending;
  const { vaultId, phoneKey } = met;
  const transcript = await transcriptAt(pending, met);
  const linkKey = await unwrapMetLink({ vaultId, clientId, transcript }, pair, bytesOf(phoneKey), bytesOf(wrapped));
  if (linkKey === undefined) {
    return giveUp(context, pending, INTRUDER);
  }
  switch (await keepLink(context, { vaultId, clientId, linkKey })) {
    case 'gone':
      return endedElsewhere(context, pending);
    case 'not-kept':
      return NOT_KEPT;
    case 'ok':
      return connected(context, 'This computer is connected: it can ask, and the owner answers on the phone.');
  }
};

type Connecting = { readonly noWait: boolean; readonly name?: string | undefined };

/* Can be stopped and run again at any point: what was begun is kept in the
   password store (AP-1). */
export const connectComputer = async (context: VaultCommandContext, { noWait, name }: Connecting): Promise<Outcome> => {
  const pending = (await workingLink(context)) === undefined ? await pendingLink(context, name) : undefined;
  if (pending === undefined) {
    return connected(context);
  }
  const refusal = pending.sent ? undefined : await send(context, pending);
  if (refusal !== undefined) {
    return refusal;
  }
  if (pending.met === undefined) {
    context.printError(`Open the request of "${pending.label}" on the phone; then both show the same code. If this program stops: secret vault connect`);
  }
  const look = createLook(context, pending);
  const answer = noWait ? await withRetries(context, look) : await waitForOwner(context, look, connectPause);
  switch (answer) {
    case undefined:
      return WAITING;
    case 'refused':
      return giveUp(context, pending, REFUSED);
    case 'dead':
      return giveUp(context, pending, DEAD);
    case 'intruder':
      return giveUp(context, pending, INTRUDER);
    case 'gone':
      return endedElsewhere(context, pending);
    case 'not-kept':
      return NOT_KEPT;
    default:
      return finish(context, pending, answer);
  }
};

/* The server first: only when it has forgotten the computer, nobody can confirm
   it any more. A link that is kept goes too: the user may see only afterwards
   that the phone showed another code. */
export const cancelConnecting = async (context: VaultCommandContext): Promise<Outcome> => {
  const { approvals, keychain, site, print } = context;
  const [pending, link] = [await loadPendingLink(keychain, site), await loadLink(keychain, site)];
  const known = new Set([pending, link].flatMap((one) => (one === undefined ? [] : [one.clientId])));
  for (const clientId of known) {
    await withRetries(context, () => approvals.removeClient(clientId));
    /* In this order: a run that finishes now turns the first into the second. */
    await dropPending(context, clientId);
    await dropLink(context, clientId);
  }
  if (known.size === 0) {
    print('No connection waits for an answer, and this computer is not connected.');
  } else {
    print(link === undefined ? 'The connection was dropped; nobody can confirm it any more.' : 'This computer is not connected any more.');
  }
  return succeeded;
};
