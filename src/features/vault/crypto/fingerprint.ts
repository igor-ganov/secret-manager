type Bytes = Uint8Array<ArrayBuffer>;

/* 32 bits in a form a person compares between two screens: `0A1B 2C3D`. */
export const shortCodeOf = (bytes: Bytes): string => {
  const hex = Array.from(bytes.slice(0, 4), (byte) => byte.toString(16).padStart(2, '0')).join('').toUpperCase();
  return `${hex.slice(0, 4)} ${hex.slice(4)}`;
};

/* The device shows the same one, so that a request put in by the server can be told apart. */
export const fingerprintOf = async (publicKey: Bytes): Promise<string> =>
  shortCodeOf(new Uint8Array(await crypto.subtle.digest('SHA-256', publicKey)));
