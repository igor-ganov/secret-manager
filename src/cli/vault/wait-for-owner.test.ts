import { describe, expect, test } from 'bun:test';
import { VaultHttpError } from '../../features/vault/client/create-http-caller.ts';
import { withPatience } from './create-system-keychain.ts';
import { KeychainError } from './keychain.ts';
import { pauseAt, waitForOwner, withRetries } from './wait-for-owner.ts';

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

test('the pause grows from 1 to 5 seconds', () => {
  expect([0, 1, 2, 3, 4, 1000].map(pauseAt)).toEqual([1000, 1500, 2250, 3375, 5000, 5000]);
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
