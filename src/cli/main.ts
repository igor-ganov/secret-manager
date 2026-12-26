import { homedir, hostname } from 'node:os';
import { createApiClient, createPublicClient } from './api/create-api-client.ts';
import { createLinkClient } from './api/create-link-client.ts';
import type { CommandContext } from './commands/command.ts';
import { createConfigStore } from './config/create-config-store.ts';
import { resolveConfigPath } from './config/resolve-config-path.ts';
import { resolveDefaultServerUrl } from './config/resolve-default-server-url.ts';
import type { ConsoleIo } from './io/console-io.ts';
import { createCallbackListener } from './io/create-callback-listener.ts';
import { createConsoleIo } from './io/create-console-io.ts';
import { createLineIo } from './io/create-line-io.ts';
import { createLineReader } from './io/create-line-reader.ts';
import { createLocalFiles } from './io/create-local-files.ts';
import { openBrowser } from './io/open-browser.ts';
import { runMcp } from './mcp/run-mcp.ts';
import { runCommand } from './run-command.ts';
import { runSession } from './run-session.ts';
import { createVaultRunContext } from './vault/create-vault-run-context.ts';
import { runVault } from './vault/run-vault.ts';

const createIo = (): ConsoleIo =>
  process.stdin.isTTY
    ? createConsoleIo({ stdin: process.stdin, stdout: process.stdout, stderr: process.stderr })
    : createLineIo({ nextLine: createLineReader(Bun.stdin.stream()), stdout: process.stdout, stderr: process.stderr });

const fetchFn = (input: string, init: RequestInit) => fetch(input, init);

const configPath = resolveConfigPath({ platform: process.platform, env: process.env, homeDir: homedir() });

/* Everything a command needs except the console: the MCP server shares it
   while handing stdin and stdout to the protocol instead. */
const headless: Omit<CommandContext, 'io'> = {
  config: createConfigStore(configPath),
  createClient: createApiClient(fetchFn),
  createPublicClient: createPublicClient(fetchFn),
  readStdin: () => Bun.stdin.text(),
  defaultServerUrl: resolveDefaultServerUrl(process.env),
  deviceLabel: `Console on ${hostname()}`,
  listen: createCallbackListener,
  /* SECRET_MANAGER_NO_BROWSER keeps tests and headless boxes from launching one. */
  openBrowser: (url) => (process.env['SECRET_MANAGER_NO_BROWSER'] === undefined ? openBrowser(url) : Promise.resolve(false)),
  now: Date.now,
  files: createLocalFiles(() => process.cwd()),
  links: createLinkClient(fetchFn),
  stdoutIsTerminal: process.stdout.isTTY === true,
};

const run = async (argv: readonly string[]): Promise<number> => {
  const [name, argument, ...others] = argv;
  if (name === 'vault') {
    const { deviceLabel, openBrowser: open } = headless;
    const context = createVaultRunContext({ io: createIo(), configPath, deviceLabel, env: process.env, openBrowser: open });
    return runVault(context, argument === undefined ? [] : [argument, ...others]);
  }
  if (name === 'mcp') {
    return runMcp({ ...headless, printError: (text) => process.stderr.write(`${text}\n`) }, argument);
  }
  const context: CommandContext = { io: createIo(), ...headless };
  return argv.length === 0 ? runSession(context) : runCommand(context, argv);
};

process.exit(await run(process.argv.slice(2)));
