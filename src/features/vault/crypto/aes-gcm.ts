const IV_BYTES = 12;
const TAG_BYTES = 16;

type Bytes = Uint8Array<ArrayBuffer>;

/* Layout: 12-byte random IV, then ciphertext with its 16-byte tag. */
export const encryptBytes = async (key: CryptoKey, additionalData: Bytes, plain: Bytes): Promise<Bytes> => {
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const sealed = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData }, key, plain));
  const out = new Uint8Array(IV_BYTES + sealed.length);
  out.set(iv);
  out.set(sealed, IV_BYTES);
  return out;
};

/* `undefined` for anything that does not authenticate; the reason is not told
   apart, there is nothing a caller could do with it. */
export const decryptBytes = async (key: CryptoKey, additionalData: Bytes, sealed: Bytes): Promise<Bytes | undefined> => {
  if (sealed.length < IV_BYTES + TAG_BYTES) {
    return undefined;
  }
  try {
    const iv = sealed.slice(0, IV_BYTES);
    return new Uint8Array(
      await crypto.subtle.decrypt({ name: 'AES-GCM', iv, additionalData }, key, sealed.slice(IV_BYTES)),
    );
  } catch {
    return undefined;
  }
};
