import type { News, OwnerNotifier } from '../approval/approval-routes.ts';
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

const TIMEOUT_MS = 10_000;
/* The service does not know this address any more. */
const GONE: ReadonlySet<number> = new Set([404, 410]);

export const createPushNotifier = ({ store, key, subject, fetch, now }: Dependencies): OwnerNotifier => {
  const send = async (address: PushAddress, news: News): Promise<number> => {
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
      body: await encryptPush(address, new TextEncoder().encode(news)),
    });
    return response.status;
  };

  /* One phone that cannot be reached must not keep the others silent. */
  const tell = async (vaultId: string, address: PushAddress, news: News): Promise<void> => {
    try {
      const status = isPushEndpoint(address.endpoint) ? await send(address, news) : 410;
      if (GONE.has(status)) {
        await store.drop(vaultId, address);
      } else if (status >= 300) {
        console.error(`A notification was refused: ${status}`);
      }
    } catch (error) {
      console.error('A notification was not sent:', error instanceof Error ? error.name : 'unknown');
    }
  };

  /* Who asks for what is read after the unlock (AP-3.1). */
  const tellAll = async (vaultId: string, isAllowed: Promise<boolean>, newsOf: () => Promise<News>): Promise<void> => {
    try {
      if (await isAllowed) {
        const [addresses, news] = [await store.list(vaultId), await newsOf()];
        await Promise.all(addresses.map((address) => tell(vaultId, address, news)));
      }
    } catch (error) {
      console.error('Nobody was notified:', error instanceof Error ? error.name : 'unknown');
    }
  };

  return {
    tell: (vaultId, news) => tellAll(vaultId, store.mayTell(vaultId), async () => news),
    tellLate: (vaultId, newsOf) => tellAll(vaultId, store.mayTellLate(vaultId), newsOf),
  };
};
