import { describe, expect, test } from 'bun:test';
import { fakeIssuer } from '@igor-ganov/sso-client/testing';
import { consoleReturn } from '../../features/vault/console/console-return.ts';
import { createVaultSession } from './create-vault-session.ts';
import { createMemoryKeychain } from './keychain.ts';

const RESOURCE = 'https://secret.test/api/vault';

const build = async (now = Date.now) => {
  const issuer = await fakeIssuer({ user: { sub: 'owner' }, resources: [RESOURCE] });
  const keychain = createMemoryKeychain();
  /* The person's browser: the SSO, then the site's page, then this computer. */
  const browse = async (url: string): Promise<boolean> => {
    const back = issuer.authorize(url);
    const local = consoleReturn(new Request(back)).headers.get('location');
    await fetch(local ?? '');
    return true;
  };
  const connect = (openBrowser: (url: string) => Promise<boolean> = browse) =>
    createVaultSession({ issuer: issuer.issuer, site: 'https://secret.test', keychain, openBrowser, showLink: () => undefined, fetch: issuer.fetch, now, timeoutMs: 500 });
  return { issuer, keychain, connect };
};

const subjectOf = (token = '') => JSON.parse(atob((token.split('.')[1] ?? '').replaceAll('-', '+').replaceAll('_', '/')));

describe('console sign-in through the SSO (V-4.1)', () => {
  test('signs in once; later runs get tokens for the vault without a browser', async () => {
    const { connect, issuer } = await build();
    expect(await connect().signIn()).toBe('signed-in');
    const nobody = async () => {
      throw new Error('no browser expected');
    };
    const token = await connect(nobody).accessToken();
    expect(subjectOf(token)).toMatchObject({ sub: 'owner', aud: RESOURCE });
    expect(await connect(nobody).accessToken()).toBeString();
    expect(issuer.reuseDetected()).toBe(0);
  });

  test('several runs at the same time never present one refresh token twice', async () => {
    const { connect, issuer } = await build();
    await connect().signIn();
    const tokens = await Promise.all(Array.from({ length: 5 }, () => connect().accessToken()));
    expect(tokens.every((token) => token !== undefined)).toBe(true);
    expect(issuer.reuseDetected()).toBe(0);
  });

  test('not signed in, refused and abandoned are told apart', async () => {
    const { connect, issuer } = await build();
    expect(await connect().accessToken()).toBeUndefined();
    issuer.setUser(undefined);
    expect(await connect().signIn()).toBe('refused');
    expect(await connect(async () => true).signIn()).toBe('timed-out');
    expect(await connect().accessToken()).toBeUndefined();
  });

  test('an answer with a foreign state is not accepted', async () => {
    const { connect } = await build();
    const planted = async (url: string) => {
      const port = new URL(url).searchParams.get('state')?.split('.')[0];
      await fetch(`http://127.0.0.1:${port}/callback?code=stolen&state=${port}.other`);
      return true;
    };
    expect(await connect(planted).signIn()).not.toBe('signed-in');
  });

  test('sign-out forgets the token on this computer', async () => {
    const { connect } = await build();
    await connect().signIn();
    await connect().forget();
    expect(await connect().accessToken()).toBeUndefined();
  });
});
