/* JSON keeps the borders between fields, so no two contexts share bytes. */
export const bindContext = (...fields: readonly (string | number)[]): Uint8Array<ArrayBuffer> =>
  new TextEncoder().encode(JSON.stringify(fields));
