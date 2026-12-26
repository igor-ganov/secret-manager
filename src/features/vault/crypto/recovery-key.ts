import { fromBase32, toBase32 } from './base32.ts';
import { crc24 } from './crc24.ts';

const KEY_BYTES = 32;
const CHECK_BYTES = 3;

type Bytes = Uint8Array<ArrayBuffer>;

const checkOf = (key: Uint8Array): readonly number[] => {
  const crc = crc24(key);
  return [crc >>> 16, (crc >>> 8) & 0xff, crc & 0xff];
};

export const createRecoveryKey = (): Bytes => crypto.getRandomValues(new Uint8Array(KEY_BYTES));

/* 256 bits and a check, 14 groups of 4 characters, for paper (V-2.4). */
export const formatRecoveryKey = (key: Bytes): string =>
  (toBase32(Uint8Array.from([...key, ...checkOf(key)])).match(/.{4}/g) ?? []).join('-');

export const parseRecoveryKey = (typed: string): Bytes | undefined => {
  const bytes = fromBase32(typed.toUpperCase().replace(/[\s-]/g, ''));
  if (bytes?.length !== KEY_BYTES + CHECK_BYTES) {
    return undefined;
  }
  const key = bytes.slice(0, KEY_BYTES);
  return checkOf(key).every((byte, index) => byte === bytes[KEY_BYTES + index]) ? key : undefined;
};
