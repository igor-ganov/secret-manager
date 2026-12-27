import { z } from 'zod';

const CLAIMS = z.object({ exp: z.number() });

/* When an access token ends, in milliseconds; 0 when it does not say, so that
   it is never kept. The server checks the token, this only reads it. */
export const tokenEnd = (token: string): number => {
  try {
    return CLAIMS.parse(JSON.parse(Buffer.from(token.split('.')[1] ?? '', 'base64url').toString('utf8'))).exp * 1000;
  } catch {
    return 0;
  }
};
