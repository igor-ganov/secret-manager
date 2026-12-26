const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

/* Whole 5-byte groups only (8 characters each), so there is no padding. */
export const toBase32 = (bytes: Uint8Array): string => {
  const bits = Array.from(bytes, (byte) => byte.toString(2).padStart(8, '0')).join('');
  return (bits.match(/.{5}/g) ?? []).map((five) => ALPHABET[Number.parseInt(five, 2)]).join('');
};

export const fromBase32 = (text: string): Uint8Array<ArrayBuffer> | undefined => {
  const digits = Array.from(text, (character) => ALPHABET.indexOf(character));
  if (text.length % 8 !== 0 || digits.includes(-1)) {
    return undefined;
  }
  const bits = digits.map((digit) => digit.toString(2).padStart(5, '0')).join('');
  return Uint8Array.from(bits.match(/.{8}/g) ?? [], (eight) => Number.parseInt(eight, 2));
};
