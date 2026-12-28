import { describe, expect, test } from 'bun:test';
import { z } from 'zod';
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

  test('the page of a connecting computer runs nothing and knows nothing of the link', async () => {
    const answer = await createAppRequestHandler(base)(new Request('https://secret.test/connect'));
    const text = await answer.text();
    expect(answer.status).toBe(200);
    expect(answer.headers.get('content-type')).toBe('text/html; charset=utf-8');
    expect(answer.headers.get('content-security-policy')).toBe("default-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
    expect([answer.headers.get('referrer-policy'), answer.headers.get('cache-control')]).toEqual(['no-referrer', 'no-store']);
    expect(text).toContain('secret vault connect --cancel');
    expect(text).not.toMatch(/<script|<link|<img|<style|src=|href=|\son\w+=/i);
  });

  test('the application claims the address of the site', async () => {
    const answer = await createAppRequestHandler(base)(new Request('https://secret.test/.well-known/assetlinks.json'));
    expect(answer.headers.get('content-type')).toContain('application/json');
    const [claim] = z.array(z.object({ relation: z.array(z.string()), target: z.record(z.string(), z.unknown()) })).length(1).parse(await answer.json());
    expect(claim?.relation).toEqual(['delegate_permission/common.handle_all_urls']);
    expect(claim?.target).toEqual({ namespace: 'android_app', package_name: 'com.undeadliner.secret', sha256_cert_fingerprints: [expect.stringMatching(/^([0-9A-F]{2}:){31}[0-9A-F]{2}$/)] });
  });

  test('without an owner configured there is no vault, and the older API does not answer for it', async () => {
    const ask = askOf(base);
    expect(await ask('/api/vault')).toBe('404 Not found');
    expect(await ask('/api/vault/commits')).toBe('404 Not found');
  });
});
