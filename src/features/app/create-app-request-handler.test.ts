import { describe, expect, test } from 'bun:test';
import { createAppRequestHandler, type RequestHandler } from './create-app-request-handler.ts';

const answering = (name: string) => async () => new Response(name);
const base = { api: answering('api'), links: answering('links') };

const askOf = (handlers: Parameters<typeof createAppRequestHandler>[0]) => async (path: string) => {
  const answer = await createAppRequestHandler(handlers)(new Request(`https://secret.test${path}`));
  return `${answer.status} ${await answer.text()}`;
};

describe('which handler answers', () => {
  test('the vault has its own, apart from the older sessions (V-1.4)', async () => {
    const ask = askOf({ ...base, vault: answering('vault') });
    expect(await ask('/api/vault')).toBe('200 vault');
    expect(await ask('/api/vault/keys/k1')).toBe('200 vault');
    expect(await ask('/api/vaults')).toBe('200 api');
    expect(await ask('/api/secrets')).toBe('200 api');
  });

  test('the vault may go on after the answer, to notify the phone', async () => {
    const work: Promise<unknown>[] = [];
    const vault: RequestHandler = async (_request, background) => {
      background?.(Promise.resolve('told'));
      return new Response('vault');
    };
    await createAppRequestHandler({ ...base, vault })(new Request('https://secret.test/api/vault/asks'), (one) => void work.push(one));
    expect(await Promise.all(work)).toEqual(['told']);
  });

  test('the page that finishes a console sign-in', async () => {
    const answer = await createAppRequestHandler(base)(new Request('https://secret.test/auth/console?code=c&state=51000.s'));
    expect(answer.headers.get('location')).toBe('http://127.0.0.1:51000/callback?code=c&state=51000.s');
  });

  test('without an owner configured there is no vault, and the older API does not answer for it', async () => {
    const ask = askOf(base);
    expect(await ask('/api/vault')).toBe('404 Not found');
    expect(await ask('/api/vault/commits')).toBe('404 Not found');
  });
});
