const STEP = 256;
const LENGTH_BYTES = 4;

type Bytes = Uint8Array<ArrayBuffer>;

/* 4-byte length, the body, zeros up to the next step: the stored size tells
   only the step (design §2). */
export const pad = (body: Bytes): Bytes => {
  const out = new Uint8Array(Math.ceil((LENGTH_BYTES + body.length) / STEP) * STEP);
  new DataView(out.buffer).setUint32(0, body.length);
  out.set(body, LENGTH_BYTES);
  return out;
};

export const unpad = (padded: Bytes): Bytes | undefined => {
  if (padded.length < LENGTH_BYTES) {
    return undefined;
  }
  const length = new DataView(padded.buffer, padded.byteOffset).getUint32(0);
  return length > padded.length - LENGTH_BYTES ? undefined : padded.slice(LENGTH_BYTES, LENGTH_BYTES + length);
};
