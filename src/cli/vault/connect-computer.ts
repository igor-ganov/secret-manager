import { fromBase64url, randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { OPEN_MS } from '../../features/vault/approval/approval-messages.ts';
import { formatConnectLink } from '../../features/vault/crypto/connect-link.ts';
import { CONNECT_SECRET_BYTES, proveConnect } from '../../features/vault/crypto/connect-proof.ts';
import { createPortableKeyPair, exportDevicePublicKey } from '../../features/vault/crypto/device-wrapping.ts';
import { unwrapLinkKey } from '../../features/vault/crypto/link-wrapping.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import {
  loadLink, loadPendingLink, removeLink, removePendingLink, saveLink, savePendingLink, type ComputerLink, type PendingLink,
} from './computer-link.ts';
import { renderQr } from './render-qr.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import { waitForOwner, withRetries } from './wait-for-owner.ts';

const FULL = 'Too many computers are waiting for an answer. Refuse some on the phone first.';
const NAMED = 'A connected computer has this name already. Disconnect it on the phone first, or give this computer another name.';
const REFUSED = 'The owner did not let this computer in, or nobody answered for a day. To ask again: secret vault connect';
const INTRUDER =
  'The answer was not made with the link of this computer: somebody else tried to connect it. Nothing was kept. Somebody has your sign-in, or the server is not to be trusted. To ask again: secret vault connect';
const NOT_KEPT = "The system's password store did not keep the link. Run the command again.";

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

/* Its secret is not used again, and the server need not keep its name. */
const giveUp = async ({ approvals, keychain, site }: VaultCommandContext, { clientId }: PendingLink): Promise<void> => {
  await removePendingLink(keychain, site);
  await approvals.removeClient(clientId).catch(() => undefined);
};

/* One pending connection, also when two programs start one at the same time. */
const pendingLink = async (context: VaultCommandContext): Promise<PendingLink> => {
  const { keychain, site, now } = context;
  const { link, over } = await keychain.exclusive(async () => {
    const known = await loadPendingLink(keychain, site);
    if (known !== undefined && !isOver(context, known)) {
      return { link: known, over: undefined };
    }
    const secret = crypto.getRandomValues(new Uint8Array(CONNECT_SECRET_BYTES));
    const made = { clientId: randomBase64url(12), pair: await createPortableKeyPair(), secret, madeAt: now(), sent: false };
    await savePendingLink(keychain, site, made);
    return { link: made, over: known };
  });
  if (over !== undefined) {
    await context.approvals.removeClient(over.clientId).catch(() => undefined);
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

const finish = async (context: VaultCommandContext, pending: PendingLink, vaultId: string, wrapped: string): Promise<Outcome> => {
  const { keychain, site, print } = context;
  const { clientId, pair, secret } = pending;
  const linkKey = await unwrapLinkKey({ vaultId, clientId, connectSecret: secret }, pair, bytesOf(wrapped));
  if (linkKey === undefined) {
    await giveUp(context, pending);
    return failed(INTRUDER, EXIT.rejected);
  }
  if (!(await saveLink(keychain, site, { vaultId, clientId, linkKey }))) {
    return failed(NOT_KEPT, EXIT.rejected);
  }
  print('This computer is connected: it can ask, and the owner answers on the phone.');
  return succeeded;
};

const send = async (context: VaultCommandContext, pending: PendingLink): Promise<Outcome | undefined> => {
  const { approvals, keychain, site, deviceLabel } = context;
  const claim = { clientId: pending.clientId, label: labelOf(deviceLabel), publicKey: toBase64url(await exportDevicePublicKey(pending.pair)) };
  const client = { ...claim, proof: await proveConnect(pending.secret, claim) };
  switch (await withRetries(context, () => approvals.requestLink(client))) {
    case 'named':
      return failed(NAMED, EXIT.rejected);
    case 'full':
      return failed(FULL, EXIT.rejected);
    /* `taken`: an earlier attempt arrived, only its answer was lost. */
    case 'ok':
    case 'taken':
      await savePendingLink(keychain, site, { ...pending, sent: true });
      return undefined;
  }
};

const show = ({ site, print, printError, stdoutIsTerminal }: VaultCommandContext, { clientId, secret }: PendingLink): void => {
  const link = formatConnectLink(site, { clientId, secret });
  if (stdoutIsTerminal) {
    print(renderQr(link));
  }
  print(link);
  printError('Open this link on the phone, or scan it with the application there. It is for the owner only, and works once and for a day. Scanning inside the application is safest. If the link opens in a browser, do not confirm; run secret vault connect --cancel and start again. If this program stops: secret vault connect');
};

/* Can be stopped and run again at any point: what was begun is kept in the
   password store (AP-1). */
export const connectComputer = async (context: VaultCommandContext, { noWait }: { readonly noWait: boolean }): Promise<Outcome> => {
  const { approvals, print } = context;
  if ((await workingLink(context)) !== undefined) {
    print('This computer is connected already.');
    return succeeded;
  }
  const pending = await pendingLink(context);
  const refusal = pending.sent ? undefined : await send(context, pending);
  if (refusal !== undefined) {
    return refusal;
  }
  show(context, pending);
  const look = async () => {
    const found = isOver(context, pending) ? undefined : await approvals.findLink(pending.clientId);
    return found === undefined ? 'refused' : found.wrapped === '' ? undefined : found;
  };
  const answer = noWait ? await withRetries(context, look) : await waitForOwner(context, look);
  if (answer === undefined) {
    return failed('The owner has not answered yet.', EXIT.waiting);
  }
  if (answer === 'refused') {
    await giveUp(context, pending);
    return failed(REFUSED, EXIT.refused);
  }
  return finish(context, pending, answer.vaultId, answer.wrapped);
};

/* The server first: only when it has forgotten the computer, nobody can
   confirm the link any more. */
export const cancelConnecting = async (context: VaultCommandContext): Promise<Outcome> => {
  const { approvals, keychain, site, print } = context;
  const pending = await loadPendingLink(keychain, site);
  if (pending === undefined) {
    print('No connection waits for an answer. A connected computer is disconnected on the phone.');
    return succeeded;
  }
  await withRetries(context, () => approvals.removeClient(pending.clientId));
  await removePendingLink(keychain, site);
  print('The connection was dropped; its link does not work any more.');
  return succeeded;
};
