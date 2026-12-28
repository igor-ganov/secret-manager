import { isSsoError } from '@igor-ganov/sso-client/browser';
import { createApprovalTransport } from '../../features/vault/client/create-approval-transport.ts';
import { createHttpTransport, VaultHttpError } from '../../features/vault/client/create-http-transport.ts';
import { EXIT } from '../outcome.ts';
import { KeychainError } from './keychain.ts';
import { createVaultSession, type SignInOutcome } from './create-vault-session.ts';
import { runVaultCommand, VAULT_USAGE, type VaultCommandContext } from './run-vault-command.ts';

export type VaultRunContext = Omit<VaultCommandContext, 'transport' | 'approvals'> & {
  readonly issuer: string;
  readonly openBrowser: (url: string) => Promise<boolean>;
};

const UNREACHABLE: ReadonlySet<string> = new Set([
  'ConnectionRefused', 'ConnectionClosed', 'FailedToOpenSocket', 'ECONNREFUSED', 'ECONNRESET', 'ENOTFOUND', 'ETIMEDOUT', 'Timeout',
]);

const SIGN_IN = 'Sign in first: secret vault login';

const SIGN_IN_ANSWERS: Readonly<Record<SignInOutcome, string>> = {
  'signed-in': 'Signed in.',
  refused: 'The sign-in was refused.',
  'timed-out': 'Nobody finished the sign-in in time.',
};

/* What `fetch` throws without an answer: no connection, or none in time. */
const isUnreachable = (error: unknown): boolean =>
  error instanceof Error && (error.name === 'TimeoutError' || error.name === 'AbortError' || ('code' in error && typeof error.code === 'string' && UNREACHABLE.has(error.code)));

/* `login` and `logout` are about the SSO, everything else about entries. */
export const runVault = async (context: VaultRunContext, words: readonly string[]): Promise<number> => {
  const { issuer, site, keychain, openBrowser, print, printError } = context;
  const session = createVaultSession({
    issuer,
    site,
    keychain,
    openBrowser,
    showLink: (url) => print(`Open this link if the browser did not open by itself:\n${url}`),
  });
  const [name] = words;
  if (name === undefined || name === 'help') {
    print(VAULT_USAGE);
    return name === undefined ? EXIT.usage : EXIT.ok;
  }
  try {
    if (name === 'login') {
      const outcome = await session.signIn();
      (outcome === 'signed-in' ? print : printError)(SIGN_IN_ANSWERS[outcome]);
      return outcome === 'signed-in' ? EXIT.ok : EXIT.auth;
    }
    if (name === 'logout') {
      await session.forget();
      print('Signed out on this computer.');
      return EXIT.ok;
    }
    const token = await session.accessToken();
    if (token === undefined) {
      printError(SIGN_IN);
      return EXIT.auth;
    }
    const server = {
      url: `${site}/api/vault`,
      accessToken: async () => (await session.accessToken()) ?? token,
      fetch: (url: string, init: RequestInit) => fetch(url, init),
    };
    return await runVaultCommand({ ...context, transport: createHttpTransport(server), approvals: createApprovalTransport(server) }, words);
  } catch (error) {
    if (error instanceof VaultHttpError) {
      const known = error.status === 401 ? SIGN_IN : error.status === 403 ? 'This vault is not for this account.' : undefined;
      printError(known ?? error.message);
      return error.status === 401 ? EXIT.auth : EXIT.rejected;
    }
    if (isSsoError(error)) {
      printError('The sign-in service did not answer as expected. Try again in a minute.');
      return EXIT.rejected;
    }
    if (error instanceof KeychainError) {
      printError(error.message);
      return EXIT.rejected;
    }
    if (isUnreachable(error)) {
      printError('The vault server or the sign-in service cannot be reached. Try again later.');
      return EXIT.rejected;
    }
    throw error;
  }
};
