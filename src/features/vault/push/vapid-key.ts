import { z } from 'zod';
import { toBase64url } from '../../crypto/base64url.ts';

const ALGORITHM = { name: 'ECDSA', namedCurve: 'P-256' } as const;
const LIFETIME_S = 12 * 60 * 60;

const jwk = z.object({ kty: z.literal('EC'), crv: z.literal('P-256'), x: z.string(), y: z.string(), d: z.string() });

export type VapidKey = {
  /* The uncompressed point, as a phone needs it to subscribe. */
  readonly publicKey: string;
  /* The `Authorization` header for one push service (RFC 8292). */
  readonly authorize: (endpoint: string, subject: string, now: number) => Promise<string>;
};

const part = (value: unknown): string => toBase64url(new TextEncoder().encode(JSON.stringify(value)));

const parse = (text: string): z.infer<typeof jwk> | undefined => {
  try {
    return jwk.safeParse(JSON.parse(text)).data;
  } catch {
    return undefined;
  }
};

/* `undefined` for a missing or unusable key: then there are no notifications. */
export const importVapidKey = async (text: string | undefined): Promise<VapidKey | undefined> => {
  const parsed = parse(text ?? '');
  if (parsed === undefined) {
    return undefined;
  }
  const { kty, crv, x, y } = parsed;
  try {
    const privateKey = await crypto.subtle.importKey('jwk', parsed, ALGORITHM, false, ['sign']);
    const publicKey = await crypto.subtle.importKey('jwk', { kty, crv, x, y }, ALGORITHM, true, ['verify']);
    const written = toBase64url(new Uint8Array(await crypto.subtle.exportKey('raw', publicKey)));
    return {
      publicKey: written,
      authorize: async (endpoint, subject, now) => {
        const claims = { aud: new URL(endpoint).origin, exp: Math.floor(now / 1000) + LIFETIME_S, sub: subject };
        const signed = `${part({ typ: 'JWT', alg: 'ES256' })}.${part(claims)}`;
        const signature = await crypto.subtle.sign({ name: 'ECDSA', hash: 'SHA-256' }, privateKey, new TextEncoder().encode(signed));
        return `vapid t=${signed}.${toBase64url(new Uint8Array(signature))}, k=${written}`;
      },
    };
  } catch {
    return undefined;
  }
};
