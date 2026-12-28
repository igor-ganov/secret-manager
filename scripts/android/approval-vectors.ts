import { randomBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { encodeAnswer, encodeAsk, type Answer, type Ask } from '../../src/features/vault/approval/approval-messages.ts';
import { sealAnswer, sealAsk } from '../../src/features/vault/crypto/approval-sealing.ts';
import { formatConnectLink } from '../../src/features/vault/crypto/connect-link.ts';
import { CONNECT_SECRET_BYTES, proveConnect } from '../../src/features/vault/crypto/connect-proof.ts';
import { createPortableKeyPair, exportDevicePublicKey } from '../../src/features/vault/crypto/device-wrapping.ts';
import { deriveLinkKey, exportLinkKey } from '../../src/features/vault/crypto/link-key.ts';
import { wrapLinkKey } from '../../src/features/vault/crypto/link-wrapping.ts';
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
];

const textOf = (body: Bytes): string => new TextDecoder().decode(body);

/* One connected computer, its three asks and what may be answered. `json` is the
   exact text that was sealed. */
export const buildApprovalVectors = async (vaultId: string, vaultKey: Bytes) => {
  const clientId = randomBase64url(12);
  const place = { vaultId, clientId, label: LABEL };
  const linkKey = await deriveLinkKey(vaultKey, place);
  const pair = await createPortableKeyPair();
  const publicKey = await exportDevicePublicKey(pair);
  const connectSecret = crypto.getRandomValues(new Uint8Array(CONNECT_SECRET_BYTES));
  const wrappedLink = await wrapLinkKey({ vaultId, clientId, connectSecret }, publicKey, linkKey);
  if (wrappedLink === undefined) {
    throw new Error("The computer's key was refused.");
  }
  const messages = MESSAGES.map(async ({ ask, answers }) => {
    const requestId = randomBase64url(12);
    const at = { vaultId, clientId, requestId };
    const sealedAsk = await sealAsk(linkKey, at, encodeAsk(ask));
    const sealed = answers.map(async (answer) => ({
      json: textOf(encodeAnswer(answer)),
      sealed: toBase64url(await sealAnswer(linkKey, at, sealedAsk, encodeAnswer(answer))),
    }));
    return { requestId, ask: { json: textOf(encodeAsk(ask)), sealed: toBase64url(sealedAsk) }, answers: await Promise.all(sealed) };
  });
  return {
    clientId,
    label: LABEL,
    linkKey: toBase64url(await exportLinkKey(linkKey)),
    publicKey: toBase64url(publicKey),
    privateKey: toBase64url(new Uint8Array(await crypto.subtle.exportKey('pkcs8', pair.privateKey))),
    connectSecret: toBase64url(connectSecret),
    connectLink: formatConnectLink('https://secret.undeadliner.com', { clientId, secret: connectSecret }),
    proof: await proveConnect(connectSecret, { clientId, label: LABEL, publicKey: toBase64url(publicKey) }),
    wrappedLink: toBase64url(wrappedLink),
    messages: await Promise.all(messages),
  };
};
