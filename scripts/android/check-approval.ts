import { z } from 'zod';
import { fromBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { decodeAnswer, decodeAsk } from '../../src/features/vault/approval/approval-messages.ts';
import { askHashOf, openAnswer, openAsk } from '../../src/features/vault/crypto/approval-sealing.ts';
import { commitTo, connectCodeOf, transcriptOf } from '../../src/features/vault/crypto/connect-code.ts';
import { importDeviceKeyPair } from '../../src/features/vault/crypto/device-wrapping.ts';
import { deriveLinkKey, exportLinkKey } from '../../src/features/vault/crypto/link-key.ts';
import { deriveTerminalKey } from '../../src/features/vault/crypto/terminal-key.ts';
import { unwrapMetLink } from '../../src/features/vault/crypto/met-link.ts';

type Bytes = Uint8Array<ArrayBuffer>;

const sealed = z.object({ json: z.string(), sealed: z.string() });

/* What approval-vectors.ts writes; the Kotlin writes the same. */
export const approvalVectors = z.object({
  clientId: z.string(),
  label: z.string(),
  linkKey: z.string(),
  terminalKey: z.string(),
  publicKey: z.string(),
  privateKey: z.string(),
  nonce: z.string(),
  commit: z.string(),
  phoneKey: z.string(),
  phoneNonce: z.string(),
  transcript: z.string(),
  code: z.string(),
  wrappedLink: z.string(),
  messages: z.array(z.object({ requestId: z.string(), ask: sealed, answers: z.array(sealed).min(1) })).min(1),
});

/* The text as it was sealed, and only if it also is a message of ours. */
const isRight = (opened: Bytes | undefined, json: string, decode: (body: Bytes) => unknown): boolean =>
  opened !== undefined && new TextDecoder().decode(opened) === json && decode(opened) !== undefined;

export const checkApproval = async (
  vaultId: string,
  vaultKey: Bytes,
  { clientId, label, linkKey, terminalKey, publicKey, privateKey, nonce, commit, phoneKey, phoneNonce, transcript, code, wrappedLink, messages }: z.infer<typeof approvalVectors>,
): Promise<Readonly<Record<string, boolean>>> => {
  const key = await deriveLinkKey(vaultKey, { vaultId, clientId, label });
  const terminal = await deriveTerminalKey(key);
  const pair = await importDeviceKeyPair(Uint8Array.from([...fromBase64url(publicKey), ...fromBase64url(privateKey)]));
  const claim = { clientId, label, publicKey };
  const agreed = await transcriptOf({ vaultId, ...claim, phoneKey, phoneNonce, nonce });
  const given = await unwrapMetLink({ vaultId, clientId, transcript: agreed }, pair, fromBase64url(phoneKey), fromBase64url(wrappedLink));
  const opened = messages.map(async ({ requestId, ask, answers }) => {
    const place = { vaultId, clientId, requestId };
    const sealedAsk = fromBase64url(ask.sealed);
    const own = decodeAsk(new TextEncoder().encode(ask.json))?.action === 'terminal' ? terminal : key;
    const right = answers.map(async (answer) =>
      isRight(await openAnswer(own, place, await askHashOf(sealedAsk), fromBase64url(answer.sealed)), answer.json, decodeAnswer),
    );
    return { ask: isRight(await openAsk(own, place, sealedAsk), ask.json, decodeAsk), answers: (await Promise.all(right)).every(Boolean) };
  });
  const all = await Promise.all(opened);
  return {
    linkKey: toBase64url(await exportLinkKey(key)) === linkKey,
    terminalKey: toBase64url(await exportLinkKey(terminal)) === terminalKey,
    commit: (await commitTo(claim, nonce)) === commit,
    transcript: toBase64url(agreed) === transcript,
    code: connectCodeOf(agreed) === code,
    wrappedLink: given !== undefined && toBase64url(await exportLinkKey(given)) === linkKey,
    asks: all.every(({ ask }) => ask),
    answers: all.every(({ answers }) => answers),
  };
};
