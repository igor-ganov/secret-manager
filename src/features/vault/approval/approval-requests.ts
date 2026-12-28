import { z } from 'zod';
import { id, sealed } from '../api/vault-requests.ts';
import { isPushEndpoint } from '../push/push-endpoint.ts';
import { MAX_SEALED } from './approval-messages.ts';

/* An uncompressed P-256 point is 65 bytes, which is 87 characters. */
const publicKey = z.string().regex(/^[\w-]{87}$/);

export const connectRequest = z.strictObject({ clientId: id, label: z.string().min(1).max(100), publicKey });

export const linkRequest = z.strictObject({ wrapped: sealed(1000) });

export const askRequest = z.strictObject({ requestId: id, clientId: id, ask: sealed(MAX_SEALED) });

export const answerRequest = z.strictObject({ answer: sealed(MAX_SEALED) });

export const pushRequest = z.strictObject({
  pushId: id,
  endpoint: z.string().max(2000).refine(isPushEndpoint),
  p256dh: publicKey,
  auth: z.string().regex(/^[\w-]{22}$/),
});
