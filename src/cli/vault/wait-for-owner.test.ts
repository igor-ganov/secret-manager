import { describe, expect, test } from 'bun:test';
import { VaultHttpError } from '../../features/vault/client/create-http-caller.ts';
import { withPatience } from './create-system-keychain.ts';
import { KeychainError } from './keychain.ts';
import { connectPause, waitForOwner, withRetries } from './wait-for-owner.ts';

const build = () => {
  const [pauses, said]: [number[], string[]] = [[], []];
  return { pauses, said, waiting: { wait: async (ms: number) => void pauses.push(ms), printError: (text: string) => void said.push(text) } };
};
/* One step after the other; a step that is an error is thrown. */
const steps = <T,>(...list: readonly (T | Error)[]) => {
  const left = [...list];
  return async (): Promise<T> => {
    const [next] = left.splice(0, 1);
    if (next === undefined || next instanceof Error) {
      throw next ?? new Error('no more steps');
    }
    return next;
  };
};

test('the pause is 1 to 5 seconds for 10 minutes, then grows to 30 seconds and stays there', async () => {
  const { pauses, waiting } = build();
  const DAY = 24 * 60 * 60 * 1000;
  const total = () => pauses.reduce((sum, ms) => sum + ms, 0);
  await waitForOwner(waiting, async () => (total() >= DAY ? 'answer' : undefined));
  const later = pauses.findIndex((ms) => ms > 5000);
  expect(pauses.slice(0, 6)).toEqual([1000, 1500, 2250, 3375, 5000, 5000]);
  const soon = pauses.slice(0, later).reduce((sum, ms) => sum + ms, 0);
  expect(soon).toBeGreaterThanOrEqual(10 * 60 * 1000);
  expect(soon).toBeLessThan(10 * 60 * 1000 + 5000);
  expect(pauses.slice(later, later + 6)).toEqual([7500, 11_250, 16_875, 25_312.5, 30_000, 30_000]);
  expect(Math.max(...pauses)).toBe(30_000);
  expect(pauses.length).toBeLessThan(3100);
});

test('a computer that connects looks every 3 seconds for an hour, then every 10', async () => {
  const { pauses, waiting } = build();
  await waitForOwner(waiting, async () => (pauses.length === 1300 ? 'answer' : undefined), connectPause);
  expect([...new Set(pauses.slice(0, 1200))]).toEqual([3000]);
  expect([...new Set(pauses.slice(1200))]).toEqual([10_000]);
});

describe('waiting', () => {
  test('goes on through a broken connection and says so once', async () => {
    const { pauses, said, waiting } = build();
    expect(await waitForOwner(waiting, steps<string>(new TypeError('offline'), new VaultHttpError(500), 'answer'))).toBe('answer');
    expect(pauses).toHaveLength(2);
    expect(said).toHaveLength(1);
  });

  test.each([[new VaultHttpError(401)], [new VaultHttpError(403)], [new KeychainError('silent')]])('ends on what does not pass by itself: %p', async (error) => {
    const { waiting } = build();
    await expect(waitForOwner(waiting, steps<string>(error, 'answer'))).rejects.toBe(error);
    await expect(withRetries(waiting, steps<string>(error, 'answer'))).rejects.toBe(error);
  });

  test('sending is tried four times', async () => {
    const { pauses, waiting } = build();
    const offline = new TypeError('offline');
    expect(await withRetries(waiting, steps<string>(offline, offline, offline, 'sent'))).toBe('sent');
    await expect(withRetries(waiting, steps<string>(offline, offline, offline, offline, 'sent'))).rejects.toBe(offline);
    expect(pauses).toEqual([1000, 1500, 2250, 1000, 1500, 2250]);
  });
});

describe("the system's password store", () => {
  test('may be slow, but is not waited for without end', async () => {
    expect(await withPatience(Bun.sleep(5).then(() => 'late'), 1000)).toBe('late');
    await expect(withPatience(new Promise(() => undefined), 5)).rejects.toThrow('does not answer');
  });

  test('its own messages are not passed on', async () => {
    const error = await withPatience(Promise.reject(new Error('no item "link https://secret.test"'))).catch((reason: unknown) => reason);
    expect(error).toBeInstanceOf(KeychainError);
    expect(String(error)).not.toContain('link');
  });
});
