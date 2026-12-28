import type { z } from 'zod';
import { badRequest } from '../../http-api/json-response.ts';
import type { PathParams } from '../../http-api/match-path.ts';
import type { Background } from '../../one-time-links/create-link-request-handler.ts';
import type { StoredVault } from '../store/vault-store.ts';

export type VaultRoute = {
  readonly method: string;
  readonly pattern: string;
  readonly handle: (vault: StoredVault, request: Request, params: PathParams, background: Background) => Promise<Response>;
};

export const VAULT_API_PATH = '/api/vault';

/* What was wrong is not repeated back: a mistake may carry a value (V-2.3). */
export const withBody = async <T>(
  request: Request,
  schema: z.ZodType<T>,
  use: (body: T) => Promise<Response>,
): Promise<Response> => {
  const body: unknown = await request.json().catch(() => undefined);
  const parsed = schema.safeParse(body);
  return parsed.success ? use(parsed.data) : badRequest('The request does not have the expected shape.');
};
