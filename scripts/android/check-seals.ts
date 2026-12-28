/* Opens with the TypeScript what the phone's code sealed in its unit tests:
     bun run scripts/android/check-seals.ts <sealed-by-kotlin.json>
   and checks that the committed vectors still open, so that neither side can
   change its format alone. */
import { z } from 'zod';
import { fromBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { openRemoteVault } from '../../src/features/vault/client/open-remote-vault.ts';
import type { RemoteVault } from '../../src/features/vault/client/vault-transport.ts';
import { VAULT_KEY_ALGORITHM } from '../../src/features/vault/crypto/create-vault-key.ts';
import { importDeviceKeyPair, unwrapForDevice } from '../../src/features/vault/crypto/device-wrapping.ts';
import { fingerprintOf } from '../../src/features/vault/crypto/fingerprint.ts';
import { unwrapVaultKey } from '../../src/features/vault/crypto/key-wrapping.ts';
import { parseRecoveryKey } from '../../src/features/vault/crypto/recovery-key.ts';
import { approvalVectors, checkApproval } from './check-approval.ts';
import { unwrapForPairing } from './wrap-for-pairing.ts';

const VECTORS = new URL('../../android/app/src/test/resources/vectors.json', import.meta.url);

const wrapped = z.object({ wrapped: z.string() });
const answer = z.object({
  vaultId: z.string(),
  revision: z.number(),
  manifest: z.string(),
  keys: z.array(z.object({ keyId: z.string(), kind: z.string(), label: z.string(), wrapped: z.string() })),
  entries: z.array(z.object({ entryId: z.string(), version: z.number(), body: z.string() })),
});
const sealed = z.object({
  vaultId: z.string(),
  vaultKey: z.string(),
  recovery: wrapped.extend({ typed: z.string() }),
  device: wrapped.extend({ publicKey: z.string(), privateKey: z.string(), fingerprint: z.string().optional() }),
  pairing: wrapped.extend({ secret: z.string() }),
  /* Not yet in what an older version of the phone's tests writes. */
  approval: approvalVectors.optional(),
  remote: answer,
  entries: z.array(z.record(z.string(), z.string())),
});

const sorted = (record: Readonly<Record<string, unknown>>): string =>
  JSON.stringify(Object.entries(record).sort(([a], [b]) => (a < b ? -1 : 1)));

const rawOf = async (key: CryptoKey | undefined): Promise<string> =>
  key === undefined ? 'refused' : toBase64url(new Uint8Array(await crypto.subtle.exportKey('raw', key)));

const entriesOf = async (vaultKey: CryptoKey, answered: z.infer<typeof answer>, vaultId: string): Promise<readonly string[]> => {
  /* Opening does not look at the keys, whose kinds may be newer than this code. */
  const remote: RemoteVault = { ...answered, keys: [] };
  const opened = await openRemoteVault(vaultKey, remote, vaultId, remote.revision);
  return opened.kind === 'ok'
    ? opened.entries.map(({ entryId, entry }) => sorted({ entryId, ...entry, value: toBase64url(entry.value) })).sort()
    : [opened.kind];
};

const check = async (path: string | URL): Promise<readonly string[]> => {
  const { vaultId, vaultKey, recovery, device, pairing, approval, remote, entries } = sealed.parse(await Bun.file(path).json());
  const pair = await importDeviceKeyPair(Uint8Array.from([...fromBase64url(device.publicKey), ...fromBase64url(device.privateKey)]));
  const secret = parseRecoveryKey(recovery.typed) ?? new Uint8Array(32);
  const byPairing = await unwrapForPairing(vaultId, fromBase64url(pairing.secret), fromBase64url(pairing.wrapped));
  const key = await crypto.subtle.importKey('raw', fromBase64url(vaultKey), VAULT_KEY_ALGORITHM, true, ['encrypt', 'decrypt']);
  const results = {
    recovery: (await rawOf(await unwrapVaultKey({ kind: 'recovery', vaultId, secret }, fromBase64url(recovery.wrapped)))) === vaultKey,
    device: (await rawOf(await unwrapForDevice(vaultId, pair, fromBase64url(device.wrapped)))) === vaultKey,
    /* Older versions of the phone's tests do not write it. */
    fingerprint: (device.fingerprint === undefined && path !== VECTORS) || (await fingerprintOf(fromBase64url(device.publicKey))) === device.fingerprint,
    pairing: byPairing !== undefined && toBase64url(byPairing) === vaultKey,
    entries: JSON.stringify(await entriesOf(key, remote, vaultId)) === JSON.stringify(entries.map(sorted).sort()),
    ...(approval === undefined ? { approval: path !== VECTORS } : await checkApproval(vaultId, fromBase64url(vaultKey), approval)),
  };
  return Object.entries(results).flatMap(([name, right]) => (right ? [] : [name]));
};

const paths = [VECTORS, ...process.argv.slice(2)];
const wrong = await Promise.all(paths.map(async (path) => ({ path: String(path), wrong: await check(path) })));
wrong.forEach((one) => console.log(`${one.wrong.length === 0 ? 'opens' : `DOES NOT OPEN (${one.wrong.join(', ')})`}\t${one.path}`));
process.exitCode = wrong.some((one) => one.wrong.length > 0) ? 1 : 0;
