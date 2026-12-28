type Bytes = Uint8Array<ArrayBuffer>;

/* 80 bits: more than anybody can search through for a key that shows the same. */
const SHOWN_BYTES = 10;

/* Two screens show the same one, so that a request put in by the server can be
   told apart: `0A1B 2C3D 4E5F 6071 8293`. */
export const fingerprintOf = async (publicKey: Bytes): Promise<string> => {
  const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', publicKey)).slice(0, SHOWN_BYTES);
  const hex = Array.from(hash, (byte) => byte.toString(16).padStart(2, '0')).join('').toUpperCase();
  return (hex.match(/.{4}/g) ?? []).join(' ');
};
