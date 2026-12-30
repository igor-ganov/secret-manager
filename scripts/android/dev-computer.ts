import { fromBase64url, randomBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { decodeAnswer, encodeAsk, type Answer, type Ask } from '../../src/features/vault/approval/approval-messages.ts';
import type { OwnerNotifier } from '../../src/features/vault/approval/approval-routes.ts';
import type { ApprovalStore } from '../../src/features/vault/approval/approval-store.ts';
import { askHashOf, openAnswer, sealAsk } from '../../src/features/vault/crypto/approval-sealing.ts';
import { createDeviceKeyPair, exportDevicePublicKey } from '../../src/features/vault/crypto/device-wrapping.ts';
import { commitTo, CONNECT_NONCE_BYTES, connectCodeOf, shownCode, transcriptOf } from '../../src/features/vault/crypto/connect-code.ts';
import { deriveTerminalKey } from '../../src/features/vault/crypto/terminal-key.ts';
import { unwrapMetLink } from '../../src/features/vault/crypto/met-link.ts';
import { SAMPLE_ENTRIES } from './sample-entries.ts';

type Dependencies = { readonly store: ApprovalStore; readonly notify: OwnerNotifier['tell']; readonly vaultId: string; readonly leaveLink: (request: string, look: string) => void };
type Computer = { readonly clientId: string; readonly label: string; readonly pair: CryptoKeyPair; readonly nonce: string };
type Asked = { readonly requestId: string; readonly computer: Computer; readonly action: string; readonly hash: string };

const LOOK_MS = 3000;
const HOUR = 60 * 60 * 1000;
const NAMES = 'Home router,Example mail,Demo databse';
export const DEV_SERVICES: readonly string[] = ['https://notes.example', 'https://photos.example/api', 'https://calendar.example'];
const CHALLENGE = 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM';

/* Made-up values, so they may be shown; a file is shown by its size. */
const shownOf = (answer: Answer): unknown =>
  answer.kind === 'read'
    ? answer.items.map((item) => ('entry' in item ? { ...item, entry: { ...item.entry, value: item.entry.kind === 'file' ? item.entry.value.length : new TextDecoder().decode(item.entry.value) } } : item))
    : answer;

/* Stands for the computers: it works on the store of the stand itself, and is
   written without the console's code, so that the two do not hide each other's mistakes. */
export const createDevComputer = ({ store, notify, vaultId, leaveLink }: Dependencies) => {
  const computers: Computer[] = [];
  const asked: Asked[] = [];

  const transcripts = new Map<string, { readonly phoneKey: string; readonly transcript: Uint8Array<ArrayBuffer> }>();

  const linkOf = async ({ clientId, pair }: Computer): Promise<CryptoKey | undefined> => {
    const [state, met] = [await store.lookForLink(vaultId, clientId), transcripts.get(clientId)];
    return state === undefined || state.wrapped === '' || met === undefined
      ? undefined
      : unwrapMetLink({ vaultId, clientId, transcript: met.transcript }, pair, fromBase64url(met.phoneKey), fromBase64url(state.wrapped));
  };

  /* One look of a waiting computer; the first meeting counts. */
  const look = async ({ clientId, label, pair, nonce }: Computer): Promise<void> => {
    const state = await store.lookForLink(vaultId, clientId);
    if (state === undefined || state.phoneKey === '' || transcripts.has(clientId)) {
      return;
    }
    const { phoneKey, phoneNonce } = state;
    const publicKey = toBase64url(await exportDevicePublicKey(pair));
    const transcript = await transcriptOf({ vaultId, clientId, label, publicKey, phoneKey, phoneNonce, nonce });
    transcripts.set(clientId, { phoneKey, transcript });
    await store.reveal(vaultId, clientId, nonce);
    console.log(`${label} shows the code ${shownCode(connectCodeOf(transcript))}`);
  };

  /* `forged`: the nonce does not fit the commitment, which the phone has to refuse.
     `silent`: the computer is switched off after asking. */
  const connect = async (query: URLSearchParams): Promise<unknown> => {
    const computer = { clientId: randomBase64url(12), label: query.get('label') ?? 'Test computer', pair: await createDeviceKeyPair(), nonce: randomBase64url(CONNECT_NONCE_BYTES) };
    const { clientId, label, nonce } = computer;
    const claim = { clientId, label, publicKey: toBase64url(await exportDevicePublicKey(computer.pair)) };
    const commit = await commitTo(claim, query.has('forged') ? 'another' : nonce);
    const outcome = await store.addClient(vaultId, { ...claim, commit });
    computers.push(computer);
    if (!query.has('silent')) {
      const timer = setInterval(() => void look(computer), LOOK_MS);
      setTimeout(() => clearInterval(timer), HOUR);
    }
    await notify(vaultId, 'connect');
    return { outcome, clientId };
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
    if (action === 'sign-in') {
      return {
        ...who,
        action,
        codeChallenge: CHALLENGE,
        resources: query.get('services')?.split(',').filter((one) => one !== '') ?? DEV_SERVICES,
        permissions: query.get('permissions')?.split(',') ?? [],
        hours: Number(query.get('hours') ?? 24),
        request: randomBase64url(16),
        ...(query.has('new') ? { machine: CHALLENGE } : {}),
      };
    }
    if (action === 'terminal') {
      const pinned = query.get('pinned');
      return { ...who, action, computer: 'device-1', key: 'a1'.repeat(32), login: 'b2'.repeat(32), ...(pinned === null ? {} : { pinned }) };
    }
    if (action === 'member-link') {
      const request = randomBase64url(16);
      leaveLink(request, query.get('look') ?? 'new');
      return { ...who, action, request };
    }
    return action === 'list' ? { ...who, action } : { ...who, action: 'read', names: (query.get('names') ?? NAMES).split(',') };
  };

  /* `unknown`: a kind that only a later version of the application knows. */
  const bodyOf = (action: string, query: URLSearchParams): Uint8Array<ArrayBuffer> =>
    action === 'unknown' ? new TextEncoder().encode(JSON.stringify({ ...messageOf('list', query), action })) : encodeAsk(messageOf(action, query));

  /* `broken`: an ask that belongs to another request, as a server that lies could send. */
  const ask = async (action: string, query: URLSearchParams): Promise<unknown> => {
    const [computer] = computers.slice(-1);
    const linkKey = computer === undefined ? undefined : await linkOf(computer);
    if (computer === undefined || linkKey === undefined) {
      return { outcome: 'connect a computer first and confirm it on the phone' };
    }
    const isTerminal = action === 'terminal';
    const key = isTerminal ? await deriveTerminalKey(linkKey) : linkKey;
    const requestId = randomBase64url(12);
    const place = { vaultId, clientId: computer.clientId, requestId: action === 'broken' ? 'another' : requestId };
    const sealed = await sealAsk(key, place, bodyOf(action, query));
    const outcome = await store.addAsk(vaultId, { requestId, clientId: computer.clientId, ask: toBase64url(sealed), ...(isTerminal ? { kind: 'terminal' as const } : {}) });
    asked.push({ requestId, computer, action, hash: await askHashOf(sealed) });
    await notify(vaultId, isTerminal ? 'terminal' : 'ask');
    return { outcome, requestId };
  };

  const answerOf = async ({ requestId, computer, action, hash }: Asked): Promise<unknown> => {
    const state = await store.findAsk(vaultId, requestId);
    const linkKey = await linkOf(computer);
    if (state?.state !== 'answered' || linkKey === undefined) {
      return { requestId, action, state: state?.state ?? 'gone' };
    }
    const place = { vaultId, clientId: computer.clientId, requestId };
    const opened = await openAnswer(action === 'terminal' ? await deriveTerminalKey(linkKey) : linkKey, place, hash, fromBase64url(state.answer));
    const answer = opened === undefined ? undefined : decodeAnswer(opened);
    return { requestId, action, state: state.state, answer: answer === undefined ? 'DOES NOT OPEN' : shownOf(answer) };
  };

  const state = async (): Promise<unknown> => ({
    computers: await Promise.all(
      computers.map(async (computer) => {
        const { clientId, label } = computer;
        const found = (await store.listClients(vaultId)).find((one) => one.clientId === clientId);
        const met = transcripts.get(clientId);
        const isWaiting = found?.connectedAt === 0;
        const state = found === undefined ? 'gone' : isWaiting ? 'waiting' : (await linkOf(computer)) === undefined ? 'DOES NOT OPEN' : 'connected';
        return { label, clientId, state, code: met && shownCode(connectCodeOf(met.transcript)) };
      }),
    ),
    asks: await Promise.all(asked.map(answerOf)),
  });

  return { connect, ask, state };
};
