const POLYNOMIAL = 0x864cfb;
const START = 0xb704ce;

const shift = (crc: number): number => ((crc << 1) ^ ((crc & 0x800000) === 0 ? 0 : POLYNOMIAL)) & 0xffffff;

/* CRC-24 (OpenPGP): catches typing mistakes, protects from nothing else. */
export const crc24 = (bytes: Uint8Array): number =>
  bytes.reduce((crc, byte) => Array.from({ length: 8 }).reduce<number>(shift, crc ^ (byte << 16)), START);
