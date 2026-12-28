import { fromBase64url, randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { OPEN_MS } from '../../features/vault/approval/approval-messages.ts';
import { commitTo, CONNECT_NONCE_BYTES, connectCodeOf, shownCode, transcriptOf } from '../../features/vault/crypto/connect-code.ts';
import { createPortableKeyPair, exportDevicePublicKey } from '../../features/vault/crypto/device-wrapping.ts';
import { unwrapMetLink } from '../../features/vault/crypto/met-link.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import {
  loadLink, loadPendingLink, removeLink, removePendingLink, saveLink, savePendingLink,
  type ComputerLink, type PendingLink, type SeenMeeting,
} from './computer-link.ts';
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
const NOT_KEPT = failed("The system's password store did not keep the link. Run the command again.", EXIT.rejected);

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

/* Its nonce is not used again, and the server need not keep its name. */
const giveUp = async ({ approvals, keychain, site }: VaultCommandContext, { clientId }: PendingLink): Promise<void> => {
  await removePendingLink(keychain, site);
  await approvals.removeClient(clientId).catch(() => undefined);
};

/* One pending connection, also when two programs start one at the same time.
   `name`: given by the user; another one than before means another request. */
const pendingLink = async (context: VaultCommandContext, name: string | undefined): Promise<PendingLink> => {
  const { keychain, site, now, computerName } = context;
  const wanted = name === undefined ? undefined : labelOf(name);
  const { link, old } = await keychain.exclusive(async () => {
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
const workingLink = async ({ approvals, keychain, site }: VaultCommandContext): Promise<ComputerLink | undefined> => {
  const link = await loadLink(keychain, site);
  if (link === undefined) {
    return undefined;
  }
  if ((await approvals.findLink(link.clientId))?.wrapped) {
    await removePendingLink(keychain, site);
    return link;
  }
  await removeLink(keychain, site);
  return undefined;
};

const claimOf = async ({ clientId, label, pair }: PendingLink) => ({ clientId, label, publicKey: toBase64url(await exportDevicePublicKey(pair)) });

const send = async (context: VaultCommandContext, pending: PendingLink): Promise<Outcome | undefined> => {
  const { approvals, keychain, site } = context;
  const claim = await claimOf(pending);
  const client = { ...claim, commit: await commitTo(claim, pending.nonce) };
  switch (await withRetries(context, () => approvals.requestLink(client))) {
    case 'named':
      await removePendingLink(keychain, site);
      return NAMED;
    case 'full':
      return FULL;
    /* `taken`: an earlier attempt arrived, only its answer was lost. */
    case 'ok':
    case 'taken':
      await savePendingLink(keychain, site, { ...pending, sent: true });
      return undefined;
  }
};

const transcriptAt = async (pending: PendingLink, { vaultId, phoneKey, phoneNonce }: SeenMeeting) =>
  transcriptOf({ vaultId, ...(await claimOf(pending)), phoneKey, phoneNonce, nonce: pending.nonce });

type Met = { readonly met: SeenMeeting; readonly wrapped: string };

/* One look at the server, and what follows from it. The nonce goes out for the
   first meeting only, and that one is written down before: a program that was
   killed in between must not answer another meeting. */
const createLook = (context: VaultCommandContext, pending: PendingLink) => {
  const { approvals, keychain, site, print, printError } = context;
  let { met } = pending;
  let isShown = false;

  const keep = async (meeting: SeenMeeting): Promise<SeenMeeting> => {
    await savePendingLink(keychain, site, { ...pending, sent: true, met: meeting });
    met = meeting;
    return meeting;
  };

  const reveal = async (meeting: SeenMeeting): Promise<SeenMeeting> => {
    if (meeting.revealed) {
      return meeting;
    }
    await approvals.reveal(pending.clientId, pending.nonce);
    return keep({ ...meeting, revealed: true });
  };

  const show = async (meeting: SeenMeeting): Promise<void> => {
    if (!isShown) {
      isShown = true;
      print(`Code: ${shownCode(connectCodeOf(await transcriptAt(pending, meeting)))}`);
      printError('Confirm on the phone only if it shows the same code. If it shows another one or none: secret vault connect --cancel');
    }
  };

  return async (): Promise<Met | 'refused' | 'dead' | 'intruder' | undefined> => {
    const found = isOver(context, pending) ? undefined : await approvals.findLink(pending.clientId);
    if (found === undefined) {
      return 'refused';
    }
    const { vaultId, phoneKey, phoneNonce, wrapped } = found;
    if (met === undefined && phoneKey === '') {
      return wrapped === '' ? undefined : 'intruder';
    }
    const first = met ?? (await keep({ vaultId, phoneKey, phoneNonce, revealed: false }));
    if (first.phoneKey !== phoneKey || first.phoneNonce !== phoneNonce || first.vaultId !== vaultId) {
      return 'dead';
    }
    const shown = await reveal(first);
    await show(shown);
    return wrapped === '' ? undefined : { met: shown, wrapped };
  };
};

const finish = async (context: VaultCommandContext, pending: PendingLink, { met, wrapped }: Met): Promise<Outcome> => {
  const { keychain, site, print } = context;
  const { clientId, pair } = pending;
  const { vaultId, phoneKey } = met;
  const transcript = await transcriptAt(pending, met);
  const linkKey = await unwrapMetLink({ vaultId, clientId, transcript }, pair, bytesOf(phoneKey), bytesOf(wrapped));
  if (linkKey === undefined) {
    await giveUp(context, pending);
    return INTRUDER;
  }
  if (!(await saveLink(keychain, site, { vaultId, clientId, linkKey }))) {
    return NOT_KEPT;
  }
  print('This computer is connected: it can ask, and the owner answers on the phone.');
  return succeeded;
};

type Connecting = { readonly noWait: boolean; readonly name?: string | undefined };

/* Can be stopped and run again at any point: what was begun is kept in the
   password store (AP-1). */
export const connectComputer = async (context: VaultCommandContext, { noWait, name }: Connecting): Promise<Outcome> => {
  const { print, printError } = context;
  if ((await workingLink(context)) !== undefined) {
    print('This computer is connected already.');
    return succeeded;
  }
  const pending = await pendingLink(context, name);
  const refusal = pending.sent ? undefined : await send(context, pending);
  if (refusal !== undefined) {
    return refusal;
  }
  if (pending.met === undefined) {
    printError(`Open the request of "${pending.label}" on the phone; then both show the same code. If this program stops: secret vault connect`);
  }
  const look = createLook(context, pending);
  const answer = noWait ? await withRetries(context, look) : await waitForOwner(context, look, connectPause);
  switch (answer) {
    case undefined:
      return WAITING;
    case 'refused':
      await giveUp(context, pending);
      return REFUSED;
    case 'dead':
      await giveUp(context, pending);
      return DEAD;
    case 'intruder':
      await giveUp(context, pending);
      return INTRUDER;
    default:
      return finish(context, pending, answer);
  }
};

/* The server first: only when it has forgotten the computer, nobody can
   confirm it any more. */
export const cancelConnecting = async (context: VaultCommandContext): Promise<Outcome> => {
  const { approvals, keychain, site, print } = context;
  const pending = await loadPendingLink(keychain, site);
  if (pending === undefined) {
    print('No connection waits for an answer. A connected computer is disconnected on the phone.');
    return succeeded;
  }
  await withRetries(context, () => approvals.removeClient(pending.clientId));
  await removePendingLink(keychain, site);
  print('The connection was dropped; nobody can confirm it any more.');
  return succeeded;
};
