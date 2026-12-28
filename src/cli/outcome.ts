/* Exit codes: 0 done, 1 the server rejected the request, 2 not logged in or
   token rejected, 64 usage error (EX_USAGE from sysexits). Requests to the
   owner of the vault also end as 3 refused, 4 still waiting, 5 granted only in
   part, 6 ended without an answer. */
export const EXIT = { ok: 0, rejected: 1, auth: 2, refused: 3, waiting: 4, partial: 5, ended: 6, usage: 64 } as const;

export type Outcome =
  | { readonly kind: 'ok' }
  | { readonly kind: 'error'; readonly message: string; readonly code: number };

export const succeeded: Outcome = { kind: 'ok' };

export const failed = (message: string, code: number): Outcome => ({ kind: 'error', message, code });
