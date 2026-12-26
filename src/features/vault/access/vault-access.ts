export type AccessDecision =
  | { readonly kind: 'granted'; readonly subject: string }
  /* No token, or one that is not valid here. */
  | { readonly kind: 'unauthenticated' }
  /* A valid token of a person the vault is not for. */
  | { readonly kind: 'forbidden' }
  /* The issuer's keys cannot be read now; nobody gets in. */
  | { readonly kind: 'unavailable' };

/* Who is asking. The personal service answers from the owner's SSO, the
   company one from its own sign-in (V-9.1). */
export type VaultAccess = (request: Request) => Promise<AccessDecision>;
