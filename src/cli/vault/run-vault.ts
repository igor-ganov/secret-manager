import { isSsoError } from '@igor-ganov/sso-client/browser';
import { createHttpTransport, VaultHttpError } from '../../features/vault/client/create-http-transport.ts';
import { EXIT } from '../outcome.ts';
import { createVaultSession, type SignInOutcome } from './create-vault-session.ts';
import { runVaultCommand, VAULT_USAGE, type VaultCommandContext } from './run-vault-command.ts';

export type VaultRunContext = Omit<VaultCommandContext, 'transport'> & {
  readonly issuer: string;
  readonly openBrowser: (url: string) => Promise<boolean>;
};

const SIGN_IN = 'Sign in first: secret vault login';

const SIGN_IN_ANSWERS: Readonly<Record<SignInOutcome, string>> = {
  'signed-in': 'Signed in.',
  refused: 'The sign-in was refused.',
  'timed-out': 'Nobody finished the sign-in in time.',
};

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
  try {
    const token = await session.accessToken();
    if (token === undefined) {
      printError(SIGN_IN);
      return EXIT.auth;
    }
    const transport = createHttpTransport({
      url: `${site}/api/vault`,
      accessToken: async () => (await session.accessToken()) ?? token,
      fetch: (url, init) => fetch(url, init),
    });
    return await runVaultCommand({ ...context, transport }, words);
  } catch (error) {
    if (error instanceof VaultHttpError) {
      printError(error.status === 403 ? 'This vault is not for this account.' : error.message);
      return error.status === 401 ? EXIT.auth : EXIT.rejected;
    }
    if (isSsoError(error)) {
      printError('The sign-in service did not answer as expected. Try again in a minute.');
      return EXIT.rejected;
    }
    throw error;
  }
};
