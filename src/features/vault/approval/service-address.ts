export const MAX_SERVICES = 20;
export const MAX_ADDRESS = 200;

/* The same expression is in the application. A narrow form on purpose: what the
   owner reads is the whole address, and nothing in it means something else. */
const ADDRESS = /^https:\/\/[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+(?:\/(?!\.{1,2}(?:\/|$))[A-Za-z0-9._~-]+)*$/;

export const isServiceAddress = (text: string): boolean => text.length <= MAX_ADDRESS && ADDRESS.test(text);

/* A right at the provider beside the services, such as `members.clients`. The application has words for those it knows. */
export const MAX_PERMISSIONS = 10;
export const isPermission = (text: string): boolean => text.length <= 50 && /^[a-z]+(?:\.[a-z]+)*$/.test(text);

/* How long the access may last: the provider ends it. */
export const DEFAULT_HOURS = 24;
export const MAX_HOURS = 168;

/* The id the program gave its request at the provider. */
export const isRequestId = (text: string): boolean => /^[\w-]{22}$/.test(text);

/* The S256 challenge of RFC 7636; the SHA-256 of a computer's own credential has the same form. */
export const isCodeChallenge = (text: string): boolean => /^[\w-]{43}$/.test(text);
