import { VaultHttpError } from '../../features/vault/client/create-http-caller.ts';
import { KeychainError } from './keychain.ts';

const FIRST_MS = 1000;
const GROWTH = 1.5;
/* The owner mostly answers at once or much later. An answer lives for 10
   minutes, so the longer pause loses none. */
const SOON_MS = 10 * 60 * 1000;
const LONGEST_SOON_MS = 5000;
const LONGEST_MS = 30_000;

/* `waited`: all the pauses before this one together. */
export const nextPause = (previous: number | undefined, waited: number): number =>
  previous === undefined ? FIRST_MS : Math.min(waited < SOON_MS ? LONGEST_SOON_MS : LONGEST_MS, previous * GROWTH);

/* The owner is standing there with the phone in the hand. */
const STANDING_MS = 60 * 60 * 1000;

export const connectPause: typeof nextPause = (_previous, waited) => (waited < STANDING_MS ? 3000 : 10_000);

/* These do not pass by waiting; a broken connection and a server error do. */
const isLasting = (error: unknown): boolean =>
  error instanceof KeychainError || (error instanceof VaultHttpError && (error.status === 401 || error.status === 403));

type Waiting = {
  readonly wait: (ms: number) => Promise<void>;
  readonly printError: (text: string) => void;
};

/* Asks until there is something to say. The owner may need hours, and the
   computer may sleep or lose its connection meanwhile. */
export const waitForOwner = async <T>({ wait, printError }: Waiting, look: () => Promise<T | undefined>, pauseAfter = nextPause): Promise<T> => {
  let told = false;
  let pause: number | undefined;
  let waited = 0;
  for (;;) {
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
    pause = pauseAfter(pause, waited);
    waited += pause;
    await wait(pause);
  }
};

/* For what must arrive once: a few attempts, then the error itself. */
export const withRetries = async <T>({ wait }: Pick<Waiting, 'wait'>, send: () => Promise<T>, left = 4, pause = FIRST_MS): Promise<T> => {
  try {
    return await send();
  } catch (error) {
    if (left <= 1 || isLasting(error)) {
      throw error;
    }
    await wait(pause);
    return withRetries({ wait }, send, left - 1, nextPause(pause, 0));
  }
};
