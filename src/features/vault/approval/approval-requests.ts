import { z } from 'zod';
import { id, sealed } from '../api/vault-requests.ts';
import { isPushEndpoint } from '../push/push-endpoint.ts';
import { MAX_SEALED } from './approval-messages.ts';

/* An uncompressed P-256 point is 65 bytes, which is 87 characters. */
const publicKey = z.string().regex(/^[\w-]{87}$/);

/* Read as it is written: nothing invisible, no space that is not seen. */
const label = z.string().max(100).regex(/^[^\p{C}\p{Z}\p{Default_Ignorable_Code_Point}]+(?: [^\p{C}\p{Z}\p{Default_Ignorable_Code_Point}]+)*$/u);

/* 32 bytes: a nonce or a SHA-256. The server passes them on; the phone and the
   computer check them. */
const bytes32 = z.string().regex(/^[\w-]{43}$/);

export const connectRequest = z.strictObject({ clientId: id, label, publicKey, commit: bytes32 });

export const meetingRequest = z.strictObject({ phoneKey: publicKey, phoneNonce: bytes32 });

export const nonceRequest = z.strictObject({ nonce: bytes32 });

export const linkRequest = z.strictObject({ wrapped: sealed(1000) });

export const askRequest = z.strictObject({ requestId: id, clientId: id, ask: sealed(MAX_SEALED), kind: z.literal('terminal').exactOptional() });

export const answerRequest = z.strictObject({ answer: sealed(MAX_SEALED) });

export const pushRequest = z.strictObject({
  pushId: id,
  endpoint: z.string().max(2000).refine(isPushEndpoint),
  p256dh: publicKey,
  auth: z.string().regex(/^[\w-]{22}$/),
});
