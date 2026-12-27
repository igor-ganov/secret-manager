import { describe, expect, test } from 'bun:test';
import { consoleReturn, CONSOLE_RETURN_PATH } from './console-return.ts';

const at = (query: string) => consoleReturn(new Request(`https://secret.test${CONSOLE_RETURN_PATH}?${query}`));

describe('page that hands the sign-in to the console', () => {
  test('sends the answer to the port in the state, on this computer only', () => {
    const answer = at('code=c%261&state=51000.abc&iss=https%3A%2F%2Fsso.test');
    expect(answer.status).toBe(302);
    expect(answer.headers.get('location')).toBe('http://127.0.0.1:51000/callback?code=c%261&state=51000.abc&iss=https%3A%2F%2Fsso.test');
    expect(answer.headers.get('cache-control')).toBe('no-store');
    expect(answer.headers.get('referrer-policy')).toBe('no-referrer');
  });

  test('passes on a refusal', () => {
    expect(at('error=access_denied&state=51000.abc').headers.get('location')).toBe('http://127.0.0.1:51000/callback?error=access_denied&state=51000.abc');
  });

  test.each(['', 'state=abc', 'state=80.abc', 'state=70000.abc', 'state=evil.test%3A5000.abc', 'state=51000%40evil.test.abc', 'state=051000.abc'])(
    'goes nowhere with "%s"',
    (query) => {
      const answer = at(query);
      expect(answer.status).toBe(400);
      expect(answer.headers.get('location') ?? undefined).toBeUndefined();
    },
  );
});
