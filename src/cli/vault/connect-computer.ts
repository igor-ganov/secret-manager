import { fromBase64url, randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { createPortableKeyPair, exportDevicePublicKey, unwrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import { fingerprintOf } from '../../features/vault/crypto/fingerprint.ts';
import { linkCheckOf } from '../../features/vault/crypto/link-key.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import {
  loadLink, loadPendingLink, removeLink, removePendingLink, saveLink, savePendingLink, type ComputerLink, type PendingLink,
} from './computer-link.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import { waitForOwner, withRetries } from './wait-for-owner.ts';

const FULL = 'Too many computers are waiting for an answer. Refuse some on the phone first.';
const REFUSED = 'The owner did not let this computer in, or nobody answered for a day. To ask again: secret vault connect';
const BROKEN = 'The answer does not open with the key of this computer. Disconnect it on the phone and run the command again.';
const NOT_KEPT = "The system's password store did not keep the link. Run the command again.";

const printCheck = async (print: (text: string) => void, link: ComputerLink): Promise<void> => {
  print(`Check code: ${await linkCheckOf(link.linkKey, link)}`);
  print('The phone shows the same code for this computer. If it does not, disconnect the computer there: somebody stands in between.');
};

const bytesOf = (text: string): Uint8Array<ArrayBuffer> => {
  try {
    return fromBase64url(text);
  } catch {
    return new Uint8Array();
  }
};

/* One pending connection, also when two programs start one at the same time. */
const pendingLink = ({ keychain, site }: VaultCommandContext): Promise<PendingLink> =>
  keychain.exclusive(async () => {
    const known = await loadPendingLink(keychain, site);
    if (known !== undefined) {
      return known;
    }
    const made = { clientId: randomBase64url(12), pair: await createPortableKeyPair(), sent: false };
    await savePendingLink(keychain, site, made);
    return made;
  });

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

const finish = async ({ keychain, site, print }: VaultCommandContext, pending: PendingLink, vaultId: string, wrapped: string): Promise<Outcome> => {
  const linkKey = await unwrapForDevice(vaultId, pending.pair, bytesOf(wrapped), 'link');
  if (linkKey === undefined) {
    await removePendingLink(keychain, site);
    return failed(BROKEN, EXIT.rejected);
  }
  const link = { vaultId, clientId: pending.clientId, linkKey };
  if (!(await saveLink(keychain, site, link))) {
    return failed(NOT_KEPT, EXIT.rejected);
  }
  print('This computer is connected: it can ask, and the owner answers on the phone.');
  await printCheck(print, link);
  return succeeded;
};

/* Can be stopped and run again at any point: what was begun is kept in the
   password store (AP-1). */
export const connectComputer = async (context: VaultCommandContext, { noWait }: { readonly noWait: boolean }): Promise<Outcome> => {
  const { approvals, keychain, site, deviceLabel, print, printError } = context;
  const link = await workingLink(context);
  if (link !== undefined) {
    print('This computer is connected already.');
    await printCheck(print, link);
    return succeeded;
  }
  const pending = await pendingLink(context);
  const publicKey = await exportDevicePublicKey(pending.pair);
  if (!pending.sent) {
    const client = { clientId: pending.clientId, label: deviceLabel.slice(0, 100), publicKey: toBase64url(publicKey) };
    if ((await withRetries(context, () => approvals.requestLink(client))) === 'full') {
      return failed(FULL, EXIT.rejected);
    }
    await savePendingLink(keychain, site, { ...pending, sent: true });
  }
  const look = async () => {
    const found = await approvals.findLink(pending.clientId);
    return found === undefined ? 'refused' : found.wrapped === '' ? undefined : found;
  };
  print(`Fingerprint: ${await fingerprintOf(publicKey)}`);
  printError('Confirm this computer in the application on the phone, if it shows the same fingerprint. If this program stops: secret vault connect');
  const answer = noWait ? await withRetries(context, look) : await waitForOwner(context, look);
  if (answer === undefined) {
    return failed('The owner has not answered yet.', EXIT.waiting);
  }
  if (answer === 'refused') {
    await removePendingLink(keychain, site);
    return failed(REFUSED, EXIT.refused);
  }
  return finish(context, pending, answer.vaultId, answer.wrapped);
};
