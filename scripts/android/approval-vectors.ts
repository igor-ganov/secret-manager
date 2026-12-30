import { randomBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { encodeAnswer, encodeAsk, type Answer, type Ask } from '../../src/features/vault/approval/approval-messages.ts';
import { sealAnswer, sealAsk } from '../../src/features/vault/crypto/approval-sealing.ts';
import { CONNECT_NONCE_BYTES, commitTo, connectCodeOf, transcriptOf } from '../../src/features/vault/crypto/connect-code.ts';
import { createPortableKeyPair, exportDevicePublicKey } from '../../src/features/vault/crypto/device-wrapping.ts';
import { deriveLinkKey, exportLinkKey } from '../../src/features/vault/crypto/link-key.ts';
import { deriveTerminalKey } from '../../src/features/vault/crypto/terminal-key.ts';
import { wrapMetLink } from '../../src/features/vault/crypto/met-link.ts';
import { SAMPLE_ENTRIES } from './sample-entries.ts';

type Bytes = Uint8Array<ArrayBuffer>;

const LABEL = 'Рабочий "laptop" 1';
const who = { program: 'Assistant', reason: 'Проверить "demo" \\ 🔑', askedAt: 1_798_452_000_000 } as const;
const [mail, library, router] = SAMPLE_ENTRIES;
if (mail === undefined || library === undefined || router === undefined) {
  throw new Error('Three sample entries are needed.');
}

const MESSAGES: readonly { readonly ask: Ask; readonly answers: readonly Answer[] }[] = [
  {
    ask: { ...who, action: 'read', names: [mail.name, 'Biblioteka', router.name, 'Large file'] },
    answers: [
      { kind: 'refused' },
      {
        kind: 'read',
        items: [{ asked: mail.name, entry: mail }, { asked: 'Biblioteka', entry: library }, { asked: router.name, refused: true }, { asked: 'Large file', tooLarge: true }],
      },
    ],
  },
  {
    ask: { ...who, action: 'list' },
    answers: [{ kind: 'list', items: SAMPLE_ENTRIES.map(({ name, group, description, kind }) => ({ name, group, description, kind })) }],
  },
  { ask: { ...who, action: 'save', entry: library }, answers: [{ kind: 'saved', name: library.name }] },
  {
    ask: { ...who, action: 'sign-in', codeChallenge: 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM', resources: ['https://notes.example', 'https://photos.example/api'], permissions: ['members.clients'], hours: 72, request: 'AbCdEfGhIjKlMnOpQrSt_-', machine: 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM' },
    answers: [{ kind: 'signed-in', code: 'made-up_code.1' }],
  },
  {
    ask: { ...who, action: 'terminal', computer: 'device-1', key: 'a1'.repeat(32), login: 'b2'.repeat(32), pinned: 'c3'.repeat(32) },
    answers: [{ kind: 'terminal', account: 'account-1', device: 'device-2', key: 'd4'.repeat(32) }, { kind: 'refused' }],
  },
  { ask: { ...who, action: 'member-link', request: 'AbCdEfGhIjKlMnOpQrSt_-' }, answers: [{ kind: 'link-made' }] },
];

const textOf = (body: Bytes): string => new TextDecoder().decode(body);

/* One connected computer, its asks and what may be answered. `json` is the
   exact text that was sealed. */
export const buildApprovalVectors = async (vaultId: string, vaultKey: Bytes) => {
  const clientId = randomBase64url(12);
  const place = { vaultId, clientId, label: LABEL };
  const linkKey = await deriveLinkKey(vaultKey, place);
  const terminalKey = await deriveTerminalKey(linkKey);
  const pair = await createPortableKeyPair();
  const publicKey = await exportDevicePublicKey(pair);
  const phone = await createPortableKeyPair();
  const claim = { clientId, label: LABEL, publicKey: toBase64url(publicKey) };
  const nonce = randomBase64url(CONNECT_NONCE_BYTES);
  const meeting = { phoneKey: toBase64url(await exportDevicePublicKey(phone)), phoneNonce: randomBase64url(CONNECT_NONCE_BYTES) };
  const transcript = await transcriptOf({ vaultId, ...claim, ...meeting, nonce });
  const wrappedLink = await wrapMetLink({ vaultId, clientId, transcript }, phone, publicKey, linkKey);
  if (wrappedLink === undefined) {
    throw new Error("The computer's key was refused.");
  }
  const messages = MESSAGES.map(async ({ ask, answers }) => {
    const requestId = randomBase64url(12);
    const at = { vaultId, clientId, requestId };
    const key = ask.action === 'terminal' ? terminalKey : linkKey;
    const sealedAsk = await sealAsk(key, at, encodeAsk(ask));
    const sealed = answers.map(async (answer) => ({
      json: textOf(encodeAnswer(answer)),
      sealed: toBase64url(await sealAnswer(key, at, sealedAsk, encodeAnswer(answer))),
    }));
    return { requestId, ask: { json: textOf(encodeAsk(ask)), sealed: toBase64url(sealedAsk) }, answers: await Promise.all(sealed) };
  });
  return {
    clientId,
    label: LABEL,
    linkKey: toBase64url(await exportLinkKey(linkKey)),
    terminalKey: toBase64url(await exportLinkKey(terminalKey)),
    publicKey: toBase64url(publicKey),
    privateKey: toBase64url(new Uint8Array(await crypto.subtle.exportKey('pkcs8', pair.privateKey))),
    nonce,
    commit: await commitTo(claim, nonce),
    ...meeting,
    phonePrivateKey: toBase64url(new Uint8Array(await crypto.subtle.exportKey('pkcs8', phone.privateKey))),
    transcript: toBase64url(transcript),
    code: connectCodeOf(transcript),
    wrappedLink: toBase64url(wrappedLink),
    messages: await Promise.all(messages),
  };
};
