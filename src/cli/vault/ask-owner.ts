import { fromBase64url, randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { decodeAnswer, encodeAsk, MAX_SEALED, type Ask } from '../../features/vault/approval/approval-messages.ts';
import { askHashOf, openAnswer, sealAsk } from '../../features/vault/crypto/approval-sealing.ts';
import { EXIT, failed, type Outcome } from '../outcome.ts';
import { askKeyOf } from './ask-key.ts';
import { loadLink, type ComputerLink } from './computer-link.ts';
import { handOverAnswer } from './hand-over-answer.ts';
import { keyInTheWay } from './key-in-the-way.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import { forgetAsk, keepAsk, type Destination, type SentAsk } from './sent-asks.ts';
import { waitForOwner, withRetries } from './wait-for-owner.ts';

export const NOT_CONNECTED = failed('This computer is not connected to the vault. Run: secret vault connect', EXIT.auth);
const DISCONNECTED = failed('This computer was disconnected on the phone. Run: secret vault connect', EXIT.auth);
const FULL = failed('Too many requests are waiting for the owner. Take some back: secret vault withdraw <request>', EXIT.rejected);
const TOO_LARGE = failed('This is too large for one request.', EXIT.rejected);
const WAITING = failed('The owner has not answered yet.', EXIT.waiting);
const ENDED = failed('This request ended: nobody answered for a day, or the answer was not collected within 10 minutes. Ask again.', EXIT.ended);
const UNREADABLE = failed('The answer is not from the owner of this vault, or was changed on the way. Nothing was taken from it.', EXIT.rejected);

const bytesOf = (text: string): Uint8Array<ArrayBuffer> => {
  try {
    return fromBase64url(text);
  } catch {
    return new Uint8Array();
  }
};

type Collecting = { readonly noWait: boolean; readonly destination: Destination | undefined };

/* The server is told only after the values are where they belong; until then
   the same request can be collected again. */
export const collectAnswer = async (context: VaultCommandContext, link: ComputerLink, ask: SentAsk, { noWait, destination }: Collecting): Promise<Outcome> => {
  const { approvals, keychain, site } = context;
  const { requestId, askHash } = ask;
  const look = async () => {
    const found = (await approvals.findAsk(requestId)) ?? { state: 'ended' as const };
    return found.state === 'waiting' ? undefined : found;
  };
  const found = noWait ? await withRetries(context, look) : await waitForOwner(context, look);
  if (found === undefined) {
    return WAITING;
  }
  if (found.state === 'ended') {
    await forgetAsk(keychain, site, requestId);
    return ENDED;
  }
  const opened = await openAnswer(await askKeyOf(link.linkKey, ask.action), { vaultId: link.vaultId, clientId: link.clientId, requestId }, askHash, bytesOf(found.answer));
  const answer = opened === undefined ? undefined : decodeAnswer(opened);
  if (answer === undefined) {
    return UNREADABLE;
  }
  const inTheWay = await keyInTheWay(context, ask, answer);
  const { outcome, kept } = inTheWay === undefined ? await handOverAnswer(context, ask, answer, destination) : { outcome: inTheWay, kept: false };
  if (!kept) {
    /* Not worth failing for: the server drops the answer by itself. */
    await withRetries(context, () => approvals.closeAsk(requestId)).catch(() => undefined);
    await forgetAsk(keychain, site, requestId);
  }
  return outcome;
};

type Plan = Pick<SentAsk, 'form' | 'destination' | 'group'> & {
  readonly noWait: boolean;
  /* Where this run may show the value although nobody said so. */
  readonly otherwise?: Destination | undefined;
};

/* Kept before it is sent, so that no request is ever without somebody who can
   collect its answer. */
export const askOwner = async (context: VaultCommandContext, message: Ask, { noWait, otherwise, ...plan }: Plan): Promise<Outcome> => {
  const { approvals, keychain, site, print, printError } = context;
  const link = await loadLink(keychain, site);
  if (link === undefined) {
    return NOT_CONNECTED;
  }
  const requestId = randomBase64url(12);
  const { vaultId, clientId, linkKey } = link;
  const sealed = await sealAsk(await askKeyOf(linkKey, message.action), { vaultId, clientId, requestId }, encodeAsk(message));
  const ask = toBase64url(sealed);
  if (ask.length > MAX_SEALED) {
    return TOO_LARGE;
  }
  const sent: SentAsk = { requestId, askHash: await askHashOf(sealed), action: message.action, names: message.action === 'read' ? message.names.length : 0, sentAt: message.askedAt, isPinned: message.action === 'terminal' && message.pinned !== undefined, ...plan };
  await keepAsk(keychain, site, sent);
  /* `taken`: an earlier attempt arrived, only its answer was lost. */
  const outcome = await withRetries(context, () => approvals.sendAsk({ requestId, clientId, ask, ...(message.action === 'terminal' ? { kind: message.action } : {}) }));
  if (outcome === 'not-connected' || outcome === 'full') {
    await forgetAsk(keychain, site, requestId);
    return outcome === 'full' ? FULL : DISCONNECTED;
  }
  if (noWait) {
    print(requestId);
    return failed(`Waiting for the owner. To collect the answer: secret vault answer ${requestId}`, EXIT.waiting);
  }
  printError(`Request ${requestId} waits for the owner's answer on the phone. If this program stops: secret vault answer ${requestId}`);
  return collectAnswer(context, link, sent, { noWait, destination: plan.destination ?? otherwise });
};
