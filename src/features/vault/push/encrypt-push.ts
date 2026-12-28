import { fromBase64url } from '../../crypto/base64url.ts';
import { createDeviceKeyPair, exportDevicePublicKey } from '../crypto/device-wrapping.ts';
import type { PushAddress } from './push-store.ts';

type Bytes = Uint8Array<ArrayBuffer>;

const CURVE = { name: 'ECDH', namedCurve: 'P-256' } as const;
const RECORD_SIZE = 4096;
/* Ends the last record (RFC 8188). */
const LAST = 2;

/* Random for every message; given only by the test with the RFC's example. */
export type PushRandomness = { readonly sender: CryptoKeyPair; readonly salt: Bytes };

const text = (value: string): Bytes => new TextEncoder().encode(value);
const joined = (...parts: readonly Bytes[]): Bytes => Uint8Array.from(parts.flatMap((part) => [...part]));

const hkdf = async (secret: Bytes, salt: Bytes, info: Bytes, length: number): Promise<Bytes> =>
  new Uint8Array(
    await crypto.subtle.deriveBits(
      { name: 'HKDF', hash: 'SHA-256', salt, info },
      await crypto.subtle.importKey('raw', secret, 'HKDF', false, ['deriveBits']),
      length * 8,
    ),
  );

const fresh = async (): Promise<PushRandomness> => ({
  sender: await createDeviceKeyPair(),
  salt: crypto.getRandomValues(new Uint8Array(16)),
});

/* RFC 8291 with the encoding aes128gcm: one record, readable by the phone only. */
export const encryptPush = async (
  { p256dh, auth }: Pick<PushAddress, 'p256dh' | 'auth'>,
  message: Bytes,
  random?: PushRandomness,
): Promise<Bytes> => {
  const { sender, salt } = random ?? (await fresh());
  const theirs = fromBase64url(p256dh);
  const ours = await exportDevicePublicKey(sender);
  const receiver = await crypto.subtle.importKey('raw', theirs, CURVE, false, []);
  const shared = new Uint8Array(await crypto.subtle.deriveBits({ name: 'ECDH', public: receiver }, sender.privateKey, 256));
  const secret = await hkdf(shared, fromBase64url(auth), joined(text('WebPush: info\0'), theirs, ours), 32);
  const contentKey = await hkdf(secret, salt, text('Content-Encoding: aes128gcm\0'), 16);
  const iv = await hkdf(secret, salt, text('Content-Encoding: nonce\0'), 12);
  const key = await crypto.subtle.importKey('raw', contentKey, 'AES-GCM', false, ['encrypt']);
  const sealed = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, joined(message, Uint8Array.of(LAST))));
  const size = new Uint8Array(4);
  new DataView(size.buffer).setUint32(0, RECORD_SIZE);
  return joined(salt, size, Uint8Array.of(ours.length), ours, sealed);
};
