export const MAX_SERVICES = 20;
export const MAX_ADDRESS = 200;

/* The same expression is in the application. A narrow form on purpose: what the
   owner reads is the whole address, and nothing in it means something else. */
const ADDRESS = /^https:\/\/[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+(?:\/(?!\.{1,2}(?:\/|$))[A-Za-z0-9._~-]+)*$/;

export const isServiceAddress = (text: string): boolean => text.length <= MAX_ADDRESS && ADDRESS.test(text);

/* The S256 challenge of RFC 7636. */
export const isCodeChallenge = (text: string): boolean => /^[\w-]{43}$/.test(text);
