import { z } from 'zod';
import { fromBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { decodeAnswer, decodeAsk } from '../../src/features/vault/approval/approval-messages.ts';
import { askHashOf, openAnswer, openAsk } from '../../src/features/vault/crypto/approval-sealing.ts';
import { importDeviceKeyPair, unwrapForDevice } from '../../src/features/vault/crypto/device-wrapping.ts';
import { fingerprintOf } from '../../src/features/vault/crypto/fingerprint.ts';
import { deriveLinkKey, exportLinkKey, linkCheckOf } from '../../src/features/vault/crypto/link-key.ts';

type Bytes = Uint8Array<ArrayBuffer>;

const sealed = z.object({ json: z.string(), sealed: z.string() });

/* What approval-vectors.ts writes; the Kotlin writes the same. */
export const approvalVectors = z.object({
  clientId: z.string(),
  label: z.string(),
  linkKey: z.string(),
  linkCheck: z.string(),
  publicKey: z.string(),
  privateKey: z.string(),
  fingerprint: z.string(),
  wrappedLink: z.string(),
  messages: z.array(z.object({ requestId: z.string(), ask: sealed, answers: z.array(sealed).min(1) })).min(1),
});

/* The text as it was sealed, and only if it also is a message of ours. */
const isRight = (opened: Bytes | undefined, json: string, decode: (body: Bytes) => unknown): boolean =>
  opened !== undefined && new TextDecoder().decode(opened) === json && decode(opened) !== undefined;

export const checkApproval = async (
  vaultId: string,
  vaultKey: Bytes,
  { clientId, label, linkKey, linkCheck, publicKey, privateKey, fingerprint, wrappedLink, messages }: z.infer<typeof approvalVectors>,
): Promise<Readonly<Record<string, boolean>>> => {
  const key = await deriveLinkKey(vaultKey, { vaultId, clientId, label });
  const pair = await importDeviceKeyPair(Uint8Array.from([...fromBase64url(publicKey), ...fromBase64url(privateKey)]));
  const given = await unwrapForDevice(vaultId, pair, fromBase64url(wrappedLink), 'link');
  const opened = messages.map(async ({ requestId, ask, answers }) => {
    const place = { vaultId, clientId, requestId };
    const sealedAsk = fromBase64url(ask.sealed);
    const right = answers.map(async (answer) =>
      isRight(await openAnswer(key, place, await askHashOf(sealedAsk), fromBase64url(answer.sealed)), answer.json, decodeAnswer),
    );
    return { ask: isRight(await openAsk(key, place, sealedAsk), ask.json, decodeAsk), answers: (await Promise.all(right)).every(Boolean) };
  });
  const all = await Promise.all(opened);
  return {
    linkKey: toBase64url(await exportLinkKey(key)) === linkKey,
    linkCheck: (await linkCheckOf(key, { vaultId, clientId })) === linkCheck,
    fingerprint: (await fingerprintOf(fromBase64url(publicKey))) === fingerprint,
    wrappedLink: given !== undefined && toBase64url(await exportLinkKey(given)) === linkKey,
    asks: all.every(({ ask }) => ask),
    answers: all.every(({ answers }) => answers),
  };
};
