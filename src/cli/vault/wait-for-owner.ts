import { VaultHttpError } from '../../features/vault/client/create-http-caller.ts';
import { KeychainError } from './keychain.ts';

const FIRST_MS = 1000;
const LONGEST_MS = 5000;

export const pauseAt = (step: number): number => Math.min(LONGEST_MS, FIRST_MS * 1.5 ** step);

/* These do not pass by waiting; a broken connection and a server error do. */
const isLasting = (error: unknown): boolean =>
  error instanceof KeychainError || (error instanceof VaultHttpError && (error.status === 401 || error.status === 403));

type Waiting = {
  readonly wait: (ms: number) => Promise<void>;
  readonly printError: (text: string) => void;
};

/* Asks until there is something to say. The owner may need hours, and the
   computer may sleep or lose its connection meanwhile. */
export const waitForOwner = async <T>({ wait, printError }: Waiting, look: () => Promise<T | undefined>): Promise<T> => {
  let told = false;
  for (let step = 0; ; step += 1) {
    try {
      const found = await look();
      if (found !== undefined) {
        return found;
      }
    } catch (error) {
      if (isLasting(error)) {
        throw error;
      }
      if (!told) {
        told = true;
        printError('The vault server cannot be reached now; still trying.');
      }
    }
    await wait(pauseAt(step));
  }
};

/* For what must arrive once: a few attempts, then the error itself. */
export const withRetries = async <T>({ wait }: Pick<Waiting, 'wait'>, send: () => Promise<T>, left = 4): Promise<T> => {
  try {
    return await send();
  } catch (error) {
    if (left <= 1 || isLasting(error)) {
      throw error;
    }
    await wait(pauseAt(4 - left));
    return withRetries({ wait }, send, left - 1);
  }
};
