import { createSsoClient, isSsoError, type BrowserEnv, type KeyValueStore } from '@igor-ganov/sso-client/browser';
import { z } from 'zod';
import { CONSOLE_RETURN_PATH } from '../../features/vault/console/console-return.ts';
import { createSignInListener, type SignInListener } from './create-sign-in-listener.ts';
import type { Keychain } from './keychain.ts';
import { tokenEnd } from './token-end.ts';

export type SignInOutcome = 'signed-in' | 'refused' | 'timed-out';

type Options = {
  readonly issuer: string;
  /* The vault's site, without a slash at the end. */
  readonly site: string;
  readonly keychain: Keychain;
  readonly openBrowser: (url: string) => Promise<boolean>;
  readonly showLink: (url: string) => void;
  readonly fetch?: BrowserEnv['fetch'];
  readonly now?: () => number;
  readonly timeoutMs?: number;
};

const CLIENT_ID = 'secret';
const STORED = z.record(z.string(), z.string());
const TIMEOUT_MS = 5 * 60 * 1000;
const LEEWAY_MS = 30 * 1000;

const mapStore = (values: Map<string, string>): KeyValueStore => ({
  get: (key) => values.get(key),
  set: (key, value) => void values.set(key, value),
  remove: (key) => void values.delete(key),
  keys: () => [...values.keys()],
});

const parseStored = (text: string | undefined): Map<string, string> => {
  try {
    return new Map(Object.entries(STORED.parse(JSON.parse(text ?? '{}'))));
  } catch {
    return new Map();
  }
};

const withPort = (address: string, port: number): string => {
  const url = new URL(address);
  url.searchParams.set('state', `${port}.${url.searchParams.get('state') ?? ''}`);
  return url.toString();
};

const withoutPort = (answer: URLSearchParams, redirectUri: string): string => {
  const query = new URLSearchParams(answer);
  query.set('state', (query.get('state') ?? '').replace(/^\d+\./, ''));
  return `${redirectUri}?${query.toString()}`;
};

const after = (ms: number): Promise<undefined> =>
  new Promise((resolve) => {
    setTimeout(() => resolve(undefined), ms).unref();
  });

/* The SSO's own client, with the keychain in place of the browser's storage. */
export const createVaultSession = ({ issuer, site, keychain, openBrowser, showLink, fetch, now, timeoutMs = TIMEOUT_MS }: Options) => {
  const redirectUri = `${site}${CONSOLE_RETURN_PATH}`;
  const name = `sso ${site}`;
  const clock = now ?? Date.now;
  /* Only in memory: a run makes many requests, and the SSO limits renewals. */
  let held: string | undefined;

  /* Reads the stored sign-in, lets `work` use it and writes back what changed. */
  const using = <T>(navigate: (url: string) => void, work: (client: ReturnType<typeof createSsoClient>) => Promise<T>): Promise<T> =>
    keychain.exclusive(async () => {
      const before = await keychain.get(name);
      const kept = parseStored(before);
      const client = createSsoClient({
        issuer,
        clientId: CLIENT_ID,
        redirectUri,
        resource: `${site}/api/vault`,
        scope: 'openid',
        storage: 'session',
        env: {
          localStorage: mapStore(new Map()),
          sessionStorage: mapStore(kept),
          locks: undefined,
          navigate,
          ...(fetch === undefined ? {} : { fetch }),
          ...(now === undefined ? {} : { now }),
        },
      });
      try {
        return await work(client);
      } finally {
        const next = JSON.stringify(Object.fromEntries(kept));
        if (next !== before) {
          await keychain.set(name, next);
        }
      }
    });

  const finish = async (client: ReturnType<typeof createSsoClient>, listener: SignInListener): Promise<SignInOutcome> => {
    const answer = await Promise.race([listener.answer, after(timeoutMs)]);
    if (answer === undefined) {
      return 'timed-out';
    }
    try {
      const { status } = await client.handleCallback(withoutPort(answer, redirectUri));
      return status === 'signed_in' ? 'signed-in' : 'refused';
    } catch (error) {
      if (isSsoError(error)) {
        return 'refused';
      }
      throw error;
    }
  };

  return {
    signIn: async (): Promise<SignInOutcome> => {
      held = undefined;
      const listener = createSignInListener();
      const visits: string[] = [];
      try {
        return await using(
          (url) => void visits.push(withPort(url, listener.port)),
          async (client) => {
            await client.signIn();
            const [address = ''] = visits;
            showLink(address);
            await openBrowser(address);
            return finish(client, listener);
          },
        );
      } finally {
        listener.close();
      }
    },

    /* `undefined`: sign in first. */
    accessToken: async (): Promise<string | undefined> => {
      if (held !== undefined && clock() < tokenEnd(held) - LEEWAY_MS) {
        return held;
      }
      held = await using(
        () => undefined,
        async (client) => {
          await client.restore();
          return client.getAccessToken();
        },
      );
      return held;
    },

    forget: (): Promise<void> => {
      held = undefined;
      return keychain.remove(name);
    },
  };
};
