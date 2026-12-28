import { unwrapVaultKey, wrapVaultKey } from './key-wrapping.ts';

type Bytes = Uint8Array<ArrayBuffer>;

const CURVE = { name: 'ECDH', namedCurve: 'P-256' } as const;
const PUBLIC_KEY_BYTES = 65;

/* The private half stays in the device's key store and cannot be exported. */
export const createDeviceKeyPair = (): Promise<CryptoKeyPair> =>
  crypto.subtle.generateKey(CURVE, false, ['deriveBits']);

/* A console has no key store that signs by itself, so its pair can be written
   out: into the system's password store, never into a file. */
export const createPortableKeyPair = (): Promise<CryptoKeyPair> => crypto.subtle.generateKey(CURVE, true, ['deriveBits']);

export const exportDeviceKeyPair = async ({ publicKey, privateKey }: CryptoKeyPair): Promise<Bytes> =>
  Uint8Array.from([
    ...new Uint8Array(await crypto.subtle.exportKey('raw', publicKey)),
    ...new Uint8Array(await crypto.subtle.exportKey('pkcs8', privateKey)),
  ]);

export const importDeviceKeyPair = async (written: Bytes): Promise<CryptoKeyPair> => ({
  publicKey: await crypto.subtle.importKey('raw', written.slice(0, PUBLIC_KEY_BYTES), CURVE, true, []),
  privateKey: await crypto.subtle.importKey('pkcs8', written.slice(PUBLIC_KEY_BYTES), CURVE, true, ['deriveBits']),
});

export const exportDevicePublicKey = async (device: CryptoKeyPair): Promise<Bytes> =>
  new Uint8Array(await crypto.subtle.exportKey('raw', device.publicKey));

/* `undefined` when the bytes are not a point on the curve. */
const importPublicKey = async (raw: Bytes): Promise<CryptoKey | undefined> => {
  try {
    return await crypto.subtle.importKey('raw', raw, CURVE, true, []);
  } catch {
    return undefined;
  }
};

/* Both public keys go into the secret, so a copy fits this pair only. */
const agree = async (privateKey: CryptoKey, theirs: CryptoKey, sender: Bytes, receiver: Bytes): Promise<Bytes> => {
  const shared = new Uint8Array(await crypto.subtle.deriveBits({ name: 'ECDH', public: theirs }, privateKey, 256));
  return new Uint8Array(await crypto.subtle.digest('SHA-256', Uint8Array.from([...shared, ...sender, ...receiver])));
};

/* `undefined` when the other side's bytes are no key. */
export const agreeAsSender = async (mine: CryptoKeyPair, receiver: Bytes): Promise<Bytes | undefined> => {
  const theirs = await importPublicKey(receiver);
  return theirs && agree(mine.privateKey, theirs, await exportDevicePublicKey(mine), receiver);
};

export const agreeAsReceiver = async (mine: CryptoKeyPair, sender: Bytes): Promise<Bytes | undefined> => {
  const theirs = await importPublicKey(sender);
  return theirs && agree(mine.privateKey, theirs, sender, await exportDevicePublicKey(mine));
};

/* From the agreed secret to the wrapped key, and back. */
type Wrap = (agreed: Bytes) => Promise<Bytes>;
type Unwrap = (agreed: Bytes, wrapped: Bytes) => Promise<CryptoKey | undefined>;

/* Layout: the one-time public key of the wrapping side, then the wrapped key. */
export const wrapForPublicKey = async (publicKey: Bytes, wrap: Wrap): Promise<Bytes | undefined> => {
  const receiver = await importPublicKey(publicKey);
  if (receiver === undefined) {
    return undefined;
  }
  const oneTime = await createDeviceKeyPair();
  const sender = await exportDevicePublicKey(oneTime);
  return Uint8Array.from([...sender, ...(await wrap(await agree(oneTime.privateKey, receiver, sender, publicKey)))]);
};

export const unwrapWithPair = async (pair: CryptoKeyPair, wrapped: Bytes, unwrap: Unwrap): Promise<CryptoKey | undefined> => {
  const senderRaw = wrapped.slice(0, PUBLIC_KEY_BYTES);
  const sender = await importPublicKey(senderRaw);
  return sender === undefined
    ? undefined
    : unwrap(await agree(pair.privateKey, sender, senderRaw, await exportDevicePublicKey(pair)), wrapped.slice(PUBLIC_KEY_BYTES));
};

export const wrapForDevice = (vaultId: string, devicePublicKey: Bytes, vaultKey: CryptoKey): Promise<Bytes | undefined> =>
  wrapForPublicKey(devicePublicKey, (secret) => wrapVaultKey({ kind: 'device', vaultId, secret }, vaultKey));

export const unwrapForDevice = (vaultId: string, device: CryptoKeyPair, wrapped: Bytes): Promise<CryptoKey | undefined> =>
  unwrapWithPair(device, wrapped, (secret, rest) => unwrapVaultKey({ kind: 'device', vaultId, secret }, rest));
