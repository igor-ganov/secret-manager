import type { OwnerNotifier } from '../approval/approval-routes.ts';
import { encryptPush } from './encrypt-push.ts';
import { isPushEndpoint } from './push-endpoint.ts';
import type { PushAddress, PushStore } from './push-store.ts';
import type { VapidKey } from './vapid-key.ts';

type Dependencies = {
  readonly store: PushStore;
  readonly key: VapidKey;
  /* Who sends: the vault's https origin. */
  readonly subject: string;
  readonly fetch: (url: string, init: RequestInit) => Promise<Response>;
  readonly now: () => number;
};

/* The same for every request: who asks for what is read after the unlock (AP-3.1). */
export const PUSH_MESSAGE = 'vault';
const TIMEOUT_MS = 10_000;
/* The service does not know this address any more. */
const GONE: ReadonlySet<number> = new Set([404, 410]);

export const createPushNotifier = ({ store, key, subject, fetch, now }: Dependencies): OwnerNotifier => {
  const send = async (address: PushAddress): Promise<number> => {
    const response = await fetch(address.endpoint, {
      method: 'POST',
      redirect: 'manual',
      signal: AbortSignal.timeout(TIMEOUT_MS),
      headers: {
        authorization: await key.authorize(address.endpoint, subject, now()),
        'content-encoding': 'aes128gcm',
        'content-type': 'application/octet-stream',
        ttl: '3600',
        urgency: 'high',
      },
      body: await encryptPush(address, new TextEncoder().encode(PUSH_MESSAGE)),
    });
    return response.status;
  };

  /* One phone that cannot be reached must not keep the others silent. */
  const tell = async (vaultId: string, address: PushAddress): Promise<void> => {
    try {
      const status = isPushEndpoint(address.endpoint) ? await send(address) : 410;
      if (GONE.has(status)) {
        await store.drop(vaultId, address);
      } else if (status >= 300) {
        console.error(`A notification was refused: ${status}`);
      }
    } catch (error) {
      console.error('A notification was not sent:', error instanceof Error ? error.name : 'unknown');
    }
  };

  const tellAll =
    (mayTell: (vaultId: string) => Promise<boolean>) =>
    async (vaultId: string): Promise<void> => {
      const addresses = await mayTell(vaultId).then((may) => (may ? store.list(vaultId) : [])).catch(() => []);
      await Promise.all(addresses.map((address) => tell(vaultId, address)));
    };

  return { tell: tellAll(store.mayTell), tellLate: tellAll(store.mayTellLate) };
};
