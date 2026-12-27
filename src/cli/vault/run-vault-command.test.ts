import { describe, expect, test } from 'bun:test';
import { createMemoryTransport } from '../../features/vault/client/create-memory-transport.ts';
import { parseRecoveryKey } from '../../features/vault/crypto/recovery-key.ts';
import { createMemoryKeychain } from './keychain.ts';
import { runVaultCommand, type VaultCommandContext } from './run-vault-command.ts';

const bytes = (text: string) => new TextEncoder().encode(text);

const build = ({ terminal = true, retype = (shown: string) => shown } = {}) => {
  const transport = createMemoryTransport();
  const disk = new Map<string, Uint8Array<ArrayBuffer>>();
  const device = (label = 'console') => {
    const out: string[] = [];
    const err: string[] = [];
    const hidden: string[] = [];
    const context: VaultCommandContext = {
      transport, site: 'https://secret.test', keychain: createMemoryKeychain(), deviceLabel: label, stdoutIsTerminal: terminal,
      print: (text) => void out.push(text),
      printError: (text) => void err.push(text),
      writeOut: async (value) => void out.push(new TextDecoder().decode(value)),
      ask: async () => retype(out.find((line) => parseRecoveryKey(line) !== undefined) ?? ''),
      askHidden: async () => hidden.shift(),
      readStdin: async () => bytes('from stdin\n'),
      readFile: async (path) => disk.get(path),
      writeNewFile: async (path, value) => (disk.has(path) ? false : (disk.set(path, value), true)),
      wait: async () => undefined,
    };
    return { out, err, hidden, run: (...args: string[]) => runVaultCommand(context, args) };
  };
  return { transport, disk, device };
};

const created = async (options?: Parameters<typeof build>[0]) => {
  const world = build(options);
  const mine = world.device();
  expect(await mine.run('create')).toBe(0);
  mine.out.length = 0;
  return { ...world, mine };
};

describe('secret vault … (V-4)', () => {
  test('create shows the recovery key once and wants it typed back', async () => {
    const { device, transport } = build();
    const mine = device();
    expect(await mine.run('create')).toBe(0);
    expect(mine.out.filter((line) => parseRecoveryKey(line) !== undefined)).toHaveLength(1);
    expect((await transport.load())?.keys.map(({ kind }) => kind).sort()).toEqual(['device', 'recovery']);
    expect(await mine.run('create')).not.toBe(0);
  });

  test('a recovery key that was not written down correctly makes no vault', async () => {
    const { device, transport } = build({ retype: () => 'something else' });
    expect(await device().run('create')).not.toBe(0);
    expect(await transport.load()).toBeUndefined();
  });

  test('the recovery key is never printed where a program could record it', async () => {
    const { device, transport } = build({ terminal: false });
    const mine = device();
    expect(await mine.run('create')).not.toBe(0);
    expect([...mine.out, ...mine.err].some((line) => parseRecoveryKey(line) !== undefined)).toBe(false);
    expect(await transport.load()).toBeUndefined();
  });

  test('saves from a hidden prompt, lists without values, reads back', async () => {
    const { mine } = await created();
    mine.hidden.push('hunter2');
    expect(await mine.run('set', 'mail', '--group', 'personal', '--about', 'opens the mailbox', '--login', 'me')).toBe(0);
    expect(await mine.run('list')).toBe(0);
    const listed = mine.out.join('\n');
    expect(listed).toContain('mail');
    expect(listed).toContain('personal');
    expect(listed).toContain('opens the mailbox');
    expect(listed).not.toContain('hunter2');
    mine.out.length = 0;
    expect(await mine.run('get', 'mail')).toBe(0);
    expect(mine.out).toEqual(['hunter2']);
  });

  test('a value goes to a program only when asked for plainly (V-4.3)', async () => {
    const { mine, disk } = await created({ terminal: true });
    disk.set('key.bin', Uint8Array.from([0, 255, 10]));
    expect(await mine.run('set', 'ssh', '--file', 'key.bin', '--about', 'server')).toBe(0);
    expect(await mine.run('get', 'ssh', '--out', 'copy.bin')).toBe(0);
    expect(disk.get('copy.bin')).toEqual(Uint8Array.from([0, 255, 10]));
    expect(await mine.run('get', 'ssh', '--out', 'copy.bin')).not.toBe(0);
  });

  test('changing keeps what was not named; removing', async () => {
    const { mine } = await created();
    expect(await mine.run('set', 'a', '--stdin', '--group', 'one', '--about', 'first')).toBe(0);
    expect(await mine.run('describe', 'a', '--about', 'second')).toBe(0);
    await mine.run('get', 'a');
    expect(mine.out.at(-1)).toBe('from stdin');
    await mine.run('list');
    expect(mine.out.join('\n')).toContain('second');
    expect(mine.out.join('\n')).toContain('one');
    expect(await mine.run('rm', 'a')).toBe(0);
    expect(await mine.run('get', 'a')).not.toBe(0);
  });

  test('import reports names and results, and fails unless all are in the vault (V-5.5)', async () => {
    const { mine, disk } = await created();
    const line = (path: string, name: string) => JSON.stringify({ vault: 'personal', path, name, group: 'g', about: 'why' });
    disk.set('plan', bytes(`${line('one.key', 'one')}\n`));
    disk.set('one.key', bytes('s3cret'));
    expect(await mine.run('import', 'plan', '--vault', 'personal')).toBe(0);
    disk.set('plan', bytes([line('one.key', 'one'), line('gone.key', 'two')].join('\n')));
    expect(await mine.run('import', 'plan', '--vault', 'personal')).toBe(1);
    expect(mine.out).toEqual(['saved\tone', 'unchanged\tone', 'no-file\ttwo']);
    expect(await mine.run('import', 'plan')).toBe(64);
    expect(disk.get('one.key')).toEqual(bytes('s3cret'));
  });

  test('a device the vault does not know opens nothing', async () => {
    const { device } = await created();
    const stranger = device('other');
    expect(await stranger.run('list')).not.toBe(0);
    expect(stranger.err.join(' ')).toContain('not connected');
  });

  test('wrong use is explained and never repeats the arguments', async () => {
    const { mine } = await created();
    for (const args of [['set'], ['set', 'x', 'pa55word'], ['set', 'x', '--about'], ['set', 'x', '--stdin', '--file', 'f'], ['nope', 'pa55word'], []]) {
      expect(await mine.run(...args)).toBe(64);
    }
    expect(mine.err.join(' ')).not.toContain('pa55word');
  });
});

test('get into a pipe is refused without --stdout', async () => {
  const { transport } = build();
  const keychain = createMemoryKeychain();
  const lines: string[] = [];
  const context = (stdoutIsTerminal: boolean): VaultCommandContext => ({
    transport, site: 's', keychain, deviceLabel: 'c', stdoutIsTerminal,
    print: (text) => void lines.push(text), printError: () => undefined, writeOut: async (value) => void lines.push(new TextDecoder().decode(value)),
    ask: async () => lines.find((line) => parseRecoveryKey(line) !== undefined), askHidden: async () => 'v4lue',
    readStdin: async () => bytes(''), readFile: async () => undefined, writeNewFile: async () => true, wait: async () => undefined,
  });
  await runVaultCommand(context(true), ['create']);
  await runVaultCommand(context(true), ['set', 'a']);
  expect(await runVaultCommand(context(false), ['get', 'a'])).not.toBe(0);
  expect(lines).not.toContain('v4lue');
  expect(await runVaultCommand(context(false), ['get', 'a', '--stdout'])).toBe(0);
  expect(lines).toContain('v4lue');
});
