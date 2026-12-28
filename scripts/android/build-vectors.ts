/* Writes the vectors the phone's tests run against:
     bun run scripts/android/build-vectors.ts
   Everything in them is made up on the spot. */
import { randomBase64url, toBase64url } from '../../src/features/crypto/base64url.ts';
import { createMemoryTransport } from '../../src/features/vault/client/create-memory-transport.ts';
import { createVaultClient } from '../../src/features/vault/client/create-vault-client.ts';
import { createSeenRevision } from '../../src/features/vault/client/seen-revision.ts';
import { bindContext } from '../../src/features/vault/crypto/bind-context.ts';
import { crc24 } from '../../src/features/vault/crypto/crc24.ts';
import { createVaultKey } from '../../src/features/vault/crypto/create-vault-key.ts';
import { createPortableKeyPair, exportDevicePublicKey, wrapForDevice } from '../../src/features/vault/crypto/device-wrapping.ts';
import { sealEntry } from '../../src/features/vault/crypto/entry-sealing.ts';
import { fingerprintOf } from '../../src/features/vault/crypto/fingerprint.ts';
import { wrapVaultKey } from '../../src/features/vault/crypto/key-wrapping.ts';
import { sealManifest } from '../../src/features/vault/crypto/manifest.ts';
import { pad } from '../../src/features/vault/crypto/padding.ts';
import { createRecoveryKey, formatRecoveryKey } from '../../src/features/vault/crypto/recovery-key.ts';
import { buildApprovalVectors } from './approval-vectors.ts';
import { SAMPLE_ENTRIES } from './sample-entries.ts';
import { wrapForPairing } from './wrap-for-pairing.ts';

type Bytes = Uint8Array<ArrayBuffer>;

const OUT = new URL('../../android/app/src/test/resources/vectors.json', import.meta.url);

const bytes = (length: number): Bytes => crypto.getRandomValues(new Uint8Array(length));
const raw = async (key: CryptoKey): Promise<Bytes> => new Uint8Array(await crypto.subtle.exportKey('raw', key));

const vaultId = randomBase64url(18);
const vaultKey = await createVaultKey();
const pair = await createPortableKeyPair();
const devicePublic = await exportDevicePublicKey(pair);
const forDevice = await wrapForDevice(vaultId, devicePublic, vaultKey);
if (forDevice === undefined) {
  throw new Error('The device key was refused.');
}
const recovery = createRecoveryKey();
const pairingSecret = bytes(32);
const [recoveryId, deviceId, pairId] = [randomBase64url(12), randomBase64url(12), randomBase64url(12)] as const;
const wrapped = {
  recovery: toBase64url(await wrapVaultKey({ kind: 'recovery', vaultId, secret: recovery }, vaultKey)),
  device: toBase64url(forDevice),
  pairing: toBase64url(await wrapForPairing(vaultId, pairingSecret, vaultKey)),
};

const transport = createMemoryTransport();
const client = createVaultClient({ transport, vaultKey, vaultId, seen: createSeenRevision() });
await client.create([
  { keyId: recoveryId, kind: 'recovery', label: 'paper', wrapped: wrapped.recovery },
  { keyId: deviceId, kind: 'device', label: 'computer', wrapped: wrapped.device },
  { keyId: pairId, kind: 'device', label: 'pairing', wrapped: wrapped.pairing },
]);
const ids = SAMPLE_ENTRIES.map(() => randomBase64url(12));
await client.update(() => SAMPLE_ENTRIES.map((entry, index) => ({ kind: 'put', entryId: ids[index] ?? '', entry })));
/* The kind `pairing` comes with the console's `vault pair`; the store's type here does not know it yet. */
const answer = async () => {
  const loaded = await transport.load();
  return loaded === undefined
    ? undefined
    : { ...loaded, keys: loaded.keys.map((key) => (key.keyId === pairId ? { ...key, kind: 'pairing' } : key)) };
};
const before = await answer();
await client.update((entries) => entries.slice(0, 2).map(({ entryId, entry }) => ({ kind: 'put', entryId, entry })));
const remote = await answer();

const place = { vaultId, entryId: 'entry-1', version: 3 };
const bodies = [new Uint8Array(0), bytes(1), bytes(252), bytes(253), bytes(5000)];
const verifier = randomBase64url(32);

const vectors = {
  vaultId,
  vaultKey: toBase64url(await raw(vaultKey)),
  contexts: [
    ['vault/entry/v1', vaultId, 'entry-1', 3],
    ['quotes " \\ / \b\f\n\r\t \u0001 \u007f \u2028 ключ 🔑', 0, Number.MAX_SAFE_INTEGER],
  ].map((fields) => ({ fields, bytes: toBase64url(bindContext(...fields)) })),
  padding: bodies.map((body) => ({ body: toBase64url(body), padded: toBase64url(pad(body)) })),
  place,
  sealed: await Promise.all(
    bodies.map(async (body) => ({ body: toBase64url(body), sealed: toBase64url(await sealEntry(vaultKey, place, body)) })),
  ),
  manifest: {
    revision: 7,
    entries: { 'entry-1': 3, 'entry-2': 1 },
    sealed: toBase64url(await sealManifest(vaultKey, vaultId, { revision: 7, entries: { 'entry-1': 3, 'entry-2': 1 } })),
  },
  recovery: { keyId: recoveryId, key: toBase64url(recovery), typed: formatRecoveryKey(recovery), crc: crc24(recovery), wrapped: wrapped.recovery },
  device: {
    keyId: deviceId,
    publicKey: toBase64url(devicePublic),
    fingerprint: await fingerprintOf(devicePublic),
    privateKey: toBase64url(new Uint8Array(await crypto.subtle.exportKey('pkcs8', pair.privateKey))),
    wrapped: wrapped.device,
  },
  pairing: {
    keyId: pairId,
    secret: toBase64url(pairingSecret),
    wrapped: wrapped.pairing,
    text: `https://secret.undeadliner.com/pair#v1.${vaultId}.${pairId}.${toBase64url(pairingSecret)}.${remote?.revision ?? 0}`,
  },
  approval: await buildApprovalVectors(vaultId, await raw(vaultKey)),
  pkce: { verifier, challenge: toBase64url(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier)))) },
  before,
  remote,
  entries: SAMPLE_ENTRIES.map((entry, index) => ({ entryId: ids[index], ...entry, value: toBase64url(entry.value) })),
};

await Bun.write(OUT, `${JSON.stringify(vectors, undefined, 2)}\n`);
console.log(`Vectors: ${SAMPLE_ENTRIES.length} entries, revision ${remote?.revision ?? 0}.`);
