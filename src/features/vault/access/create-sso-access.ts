import { createTokenVerifier, type FetchLike, type VerifyFailure } from '@igor-ganov/sso-client/server';
import type { AccessDecision, VaultAccess } from './vault-access.ts';

type SsoAccessOptions = {
  readonly issuer: string;
  /* The resource only the vault's client may ask a token for. */
  readonly audience: string;
  readonly ownerSubject: string;
  readonly fetch?: FetchLike;
};

const BEARER = /^Bearer ([^\s]+)$/;

const refusalOf = (reason: VerifyFailure): AccessDecision =>
  reason === 'keys_unavailable' ? { kind: 'unavailable' } : { kind: 'unauthenticated' };

/* Access tokens in the Authorization header only: no cookie is read, so the
   older sessions do not reach the vault and there is nothing for a foreign
   page to ride on (V-1.3, V-1.4). */
export const createSsoAccess = ({ issuer, audience, ownerSubject, ...rest }: SsoAccessOptions): VaultAccess => {
  const verifier = createTokenVerifier({ issuers: [issuer], audience, ...rest });
  return async (request) => {
    const token = BEARER.exec(request.headers.get('authorization') ?? '')?.[1];
    if (token === undefined) {
      return { kind: 'unauthenticated' };
    }
    const result = await verifier.verify(token);
    if (!result.ok) {
      return refusalOf(result.reason);
    }
    return result.claims.sub === ownerSubject ? { kind: 'granted', subject: ownerSubject } : { kind: 'forbidden' };
  };
};
