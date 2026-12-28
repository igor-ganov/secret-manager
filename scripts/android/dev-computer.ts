import { fromBase64url, randomBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { decodeAnswer, encodeAsk, type Answer, type Ask } from '../../src/features/vault/approval/approval-messages.ts';
import type { NotifyOwner } from '../../src/features/vault/approval/approval-routes.ts';
import type { ApprovalStore } from '../../src/features/vault/approval/approval-store.ts';
import { askHashOf, openAnswer, sealAsk } from '../../src/features/vault/crypto/approval-sealing.ts';
import { createDeviceKeyPair, exportDevicePublicKey, unwrapForDevice } from '../../src/features/vault/crypto/device-wrapping.ts';
import { fingerprintOf } from '../../src/features/vault/crypto/fingerprint.ts';
import { linkCheckOf } from '../../src/features/vault/crypto/link-key.ts';
import { SAMPLE_ENTRIES } from './sample-entries.ts';

type Dependencies = { readonly store: ApprovalStore; readonly notify: NotifyOwner; readonly vaultId: string };
type Computer = { readonly clientId: string; readonly label: string; readonly pair: CryptoKeyPair };
type Asked = { readonly requestId: string; readonly computer: Computer; readonly action: string; readonly hash: string };

const HOUR = 60 * 60 * 1000;
const NAMES = 'Home router,Example mail,Demo databse';

/* Made-up values, so they may be shown; a file is shown by its size. */
const shownOf = (answer: Answer): unknown =>
  answer.kind === 'read'
    ? answer.items.map((item) => ('entry' in item ? { ...item, entry: { ...item.entry, value: item.entry.kind === 'file' ? item.entry.value.length : new TextDecoder().decode(item.entry.value) } } : item))
    : answer;

/* Stands for the computers: it works on the store of the stand itself, and is
   written without the console's code, so that the two do not hide each other's mistakes. */
export const createDevComputer = ({ store, notify, vaultId }: Dependencies) => {
  const computers: Computer[] = [];
  const asked: Asked[] = [];

  const linkOf = async ({ clientId, pair }: Computer): Promise<CryptoKey | undefined> => {
    const wrapped = (await store.findLink(vaultId, clientId)) ?? '';
    return wrapped === '' ? undefined : unwrapForDevice(vaultId, pair, fromBase64url(wrapped), 'link');
  };

  const connect = async (query: URLSearchParams): Promise<unknown> => {
    const computer = { clientId: randomBase64url(12), label: query.get('label') ?? 'Test computer', pair: await createDeviceKeyPair() };
    const publicKey = await exportDevicePublicKey(computer.pair);
    const outcome = await store.addClient(vaultId, { clientId: computer.clientId, label: computer.label, publicKey: toBase64url(publicKey) });
    computers.push(computer);
    await notify(vaultId);
    return { outcome, clientId: computer.clientId, fingerprint: await fingerprintOf(publicKey) };
  };

  const messageOf = (action: string, query: URLSearchParams): Ask => {
    const who = {
      program: query.get('program') ?? 'Assistant',
      reason: query.get('reason') ?? 'To check the demo page',
      askedAt: Date.now() - Number(query.get('hoursAgo') ?? 0) * HOUR,
    };
    const [sample] = SAMPLE_ENTRIES;
    if (action === 'save' && sample !== undefined) {
      const value = new TextEncoder().encode(query.get('value') ?? 'new-made-up-value');
      return { ...who, action, entry: { ...sample, name: query.get('name') ?? 'New demo entry', value } };
    }
    return action === 'list' ? { ...who, action } : { ...who, action: 'read', names: (query.get('names') ?? NAMES).split(',') };
  };

  /* `broken`: an ask that belongs to another request, as a server that lies could send. */
  const ask = async (action: string, query: URLSearchParams): Promise<unknown> => {
    const [computer] = computers.slice(-1);
    const linkKey = computer === undefined ? undefined : await linkOf(computer);
    if (computer === undefined || linkKey === undefined) {
      return { outcome: 'connect a computer first and confirm it on the phone' };
    }
    const requestId = randomBase64url(12);
    const place = { vaultId, clientId: computer.clientId, requestId: action === 'broken' ? 'another' : requestId };
    const sealed = await sealAsk(linkKey, place, encodeAsk(messageOf(action, query)));
    const outcome = await store.addAsk(vaultId, { requestId, clientId: computer.clientId, ask: toBase64url(sealed) });
    asked.push({ requestId, computer, action, hash: await askHashOf(sealed) });
    await notify(vaultId);
    return { outcome, requestId };
  };

  const answerOf = async ({ requestId, computer, action, hash }: Asked): Promise<unknown> => {
    const state = await store.findAsk(vaultId, requestId);
    const linkKey = await linkOf(computer);
    if (state?.state !== 'answered' || linkKey === undefined) {
      return { requestId, action, state: state?.state ?? 'gone' };
    }
    const place = { vaultId, clientId: computer.clientId, requestId };
    const opened = await openAnswer(linkKey, place, hash, fromBase64url(state.answer));
    const answer = opened === undefined ? undefined : decodeAnswer(opened);
    return { requestId, action, state: state.state, answer: answer === undefined ? 'DOES NOT OPEN' : shownOf(answer) };
  };

  const state = async (): Promise<unknown> => ({
    computers: await Promise.all(
      computers.map(async (computer) => {
        const linkKey = await linkOf(computer);
        return { label: computer.label, clientId: computer.clientId, check: linkKey === undefined ? 'not connected' : await linkCheckOf(linkKey, { vaultId, clientId: computer.clientId }) };
      }),
    ),
    asks: await Promise.all(asked.map(answerOf)),
  });

  return { connect, ask, state };
};
