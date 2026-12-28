import { describe, expect, test } from 'bun:test';
import { createMemoryTransport } from '../../features/vault/client/create-memory-transport.ts';
import { parseRecoveryKey } from '../../features/vault/crypto/recovery-key.ts';
import { createMemoryKeychain } from './keychain.ts';
import { runVaultCommand, type VaultCommandContext } from './run-vault-command.ts';
import { holdingContext, withKeyFlag } from './test-context.ts';

const bytes = (text: string) => new TextEncoder().encode(text);

const build = ({ terminal = true, retype = (shown: string) => shown } = {}) => {
  const transport = createMemoryTransport();
  const disk = new Map<string, Uint8Array<ArrayBuffer>>();
  const device = (label = 'console') => {
    const out: string[] = [];
    const err: string[] = [];
    const hidden: string[] = [];
    const context: VaultCommandContext = {
      ...holdingContext, transport, site: 'https://secret.test', keychain: createMemoryKeychain(), deviceLabel: label, stdoutIsTerminal: terminal,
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
    return { out, err, hidden, run: (...args: string[]) => runVaultCommand(context, withKeyFlag(args)) };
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

  test('nothing is saved from an empty input, and the old value stays', async () => {
    const { mine, disk } = await created();
    await mine.run('set', 'a', '--stdin');
    disk.set('empty', new Uint8Array());
    expect(await mine.run('set', 'a', '--file', 'empty')).not.toBe(0);
    await mine.run('get', 'a');
    expect(mine.out.at(-1)).toBe('from stdin');
  });

  test('a value the server did not keep is not called saved', async () => {
    const { mine, transport } = await created();
    Object.assign(transport, { commit: async () => true });
    expect(await mine.run('set', 'a', '--stdin')).not.toBe(0);
  });

  test('create never replaces the key this computer has, whatever the server says', async () => {
    const { mine, transport } = await created();
    await mine.run('set', 'a', '--stdin');
    const real = await transport.load();
    transport.replace(undefined);
    expect(await mine.run('create')).not.toBe(0);
    transport.replace(real);
    expect(await mine.run('get', 'a')).toBe(0);
  });

  test('the recovery key can wait in the vault for the phone, shown nowhere here (V-2.4)', async () => {
    const world = build({ terminal: false });
    const mine = world.device();
    expect(await mine.run('create', '--recovery-on-phone')).toBe(0);
    expect([...mine.out, ...mine.err].some((text) => text.split(/\s/).some((word) => parseRecoveryKey(word) !== undefined))).toBe(false);
    expect(await mine.run('get', 'Recovery key', '--out', 'paper.txt')).toBe(0);
    const paper = new TextDecoder().decode(world.disk.get('paper.txt'));
    const other = world.device('new one');
    other.hidden.push(paper);
    expect(await other.run('recover')).toBe(0);
    expect(await mine.run('create', '--recovery-on-phone')).not.toBe(0);
  });

  test('a recovery key that did not reach the vault is not lost', async () => {
    const world = build({ terminal: false });
    const mine = world.device();
    const { commit } = world.transport;
    Object.assign(world.transport, { commit: () => Promise.reject(new Error('offline')) });
    expect(await mine.run('create', '--recovery-on-phone').catch(() => 'failed')).toBe('failed');
    Object.assign(world.transport, { commit });
    expect(await mine.run('create', '--recovery-on-phone')).toBe(0);
    await mine.run('get', 'Recovery key', '--out', 'paper.txt');
    const other = world.device('new one');
    other.hidden.push(new TextDecoder().decode(world.disk.get('paper.txt')));
    expect(await other.run('recover')).toBe(0);
  });

  test('a creation whose confirmation got lost can be finished', async () => {
    const world = build({ terminal: false });
    const mine = world.device();
    const { create } = world.transport;
    Object.assign(world.transport, { create: async (made: Parameters<typeof create>[0]) => { await create(made); throw new Error('offline'); } });
    expect(await mine.run('create', '--recovery-on-phone').catch(() => 'failed')).toBe('failed');
    Object.assign(world.transport, { create });
    expect(await mine.run('create', '--recovery-on-phone')).toBe(0);
    await mine.run('get', 'Recovery key', '--out', 'paper.txt');
    const other = world.device('new one');
    other.hidden.push(new TextDecoder().decode(world.disk.get('paper.txt')));
    expect(await other.run('recover')).toBe(0);
  });

  test('a creation the server refused can be repeated', async () => {
    const { device, transport } = build();
    const mine = device();
    const { create } = transport;
    Object.assign(transport, { create: () => Promise.reject(new Error('offline')) });
    expect(await mine.run('create').catch(() => 'failed')).toBe('failed');
    Object.assign(transport, { create });
    mine.out.length = 0;
    expect(await mine.run('create')).toBe(0);
    expect(await mine.run('set', 'a', '--stdin')).toBe(0);
  });

  test('the paper key connects a computer that lost its own (V-2.4)', async () => {
    const world = build();
    const mine = world.device();
    await mine.run('create');
    const paper = mine.out.find((line) => parseRecoveryKey(line) !== undefined) ?? '';
    await mine.run('set', 'a', '--stdin');
    const other = world.device('new one');
    other.hidden.push('AAAA', paper);
    expect(await other.run('recover')).not.toBe(0);
    expect(await other.run('recover')).toBe(0);
    expect(await other.run('get', 'a')).toBe(0);
    expect(other.out.at(-1)).toBe('from stdin');
    expect((await world.transport.load())?.keys).toHaveLength(3);
  });

  test('an export opens with the paper key alone, without the server (design §6)', async () => {
    const world = build();
    const mine = world.device();
    await mine.run('create');
    const paper = mine.out.find((line) => parseRecoveryKey(line) !== undefined) ?? '';
    await mine.run('set', 'a', '--stdin', '--about', 'opens the door');
    mine.hidden.push(paper, paper);
    expect(await mine.run('export', 'copy.vault')).toBe(0);
    expect(await mine.run('export', 'copy.vault')).not.toBe(0);
    const file = new TextDecoder().decode(world.disk.get('copy.vault'));
    expect(file).not.toContain('from stdin');
    expect(file).not.toContain('opens the door');
    world.transport.replace(undefined);
    const offline = world.device('offline');
    offline.hidden.push(paper, paper, 'AAAA');
    expect(await offline.run('open-export', 'copy.vault')).toBe(0);
    expect(offline.out.join('\n')).toContain('opens the door');
    expect(offline.out.join('\n')).not.toContain('from stdin');
    expect(await offline.run('open-export', 'copy.vault', 'a', '--out', 'a.txt')).toBe(0);
    expect(world.disk.get('a.txt')).toEqual(bytes('from stdin'));
    expect(await offline.run('open-export', 'copy.vault')).not.toBe(0);
  });

  test('a junk paper copy on the server does not block the real one (V-2.4)', async () => {
    const world = build();
    const mine = world.device();
    await mine.run('create');
    const paper = mine.out.find((line) => parseRecoveryKey(line) !== undefined) ?? '';
    const remote = await world.transport.load();
    if (remote === undefined) {
      throw new Error('no vault');
    }
    const junk = ['dzE', '!!', ''].map((wrapped, index) => ({ keyId: `0${index}`, kind: 'recovery', label: 'paper', wrapped }) as const);
    world.transport.replace({ ...remote, keys: [...junk, ...remote.keys] });
    const other = world.device('new one');
    other.hidden.push(paper);
    expect(await other.run('recover')).toBe(0);
  });

  test('an export is called done only when the paper key opens it', async () => {
    const world = build();
    const mine = world.device();
    await mine.run('create');
    const paper = mine.out.find((line) => parseRecoveryKey(line) !== undefined) ?? '';
    await mine.run('set', 'a', '--stdin');
    mine.hidden.push('AAAA');
    expect(await mine.run('export', 'wrong.vault')).not.toBe(0);
    expect(world.disk.has('wrong.vault')).toBe(false);
    const remote = await world.transport.load();
    for (const damaged of [remote && { ...remote, entries: [] }, remote && { ...remote, keys: remote.keys.filter(({ kind }) => kind !== 'recovery') }]) {
      world.transport.replace(damaged);
      mine.hidden.push(paper);
      expect(await mine.run('export', 'damaged.vault')).not.toBe(0);
    }
    expect(world.disk.has('damaged.vault')).toBe(false);
  });

  test('describe and rm notice a server that kept nothing', async () => {
    const { mine, transport } = await created();
    await mine.run('set', 'a', '--stdin');
    Object.assign(transport, { commit: async () => true });
    expect(await mine.run('describe', 'a', '--about', 'new')).not.toBe(0);
    expect(await mine.run('rm', 'a')).not.toBe(0);
  });

  test('recover does not accept a state older than this computer has seen', async () => {
    const world = build();
    const mine = world.device();
    await mine.run('create');
    const paper = mine.out.find((line) => parseRecoveryKey(line) !== undefined) ?? '';
    const old = await world.transport.load();
    await mine.run('set', 'a', '--stdin');
    world.transport.replace(old && { ...old, keys: old.keys.filter(({ kind }) => kind === 'recovery') });
    mine.hidden.push(paper);
    expect(await mine.run('recover')).not.toBe(0);
  });

  test('labels from the server cannot steer the terminal', async () => {
    const { mine, transport } = await created();
    await transport.addKey({ keyId: 'x', kind: 'device', label: 'a\u001b[2Jb', wrapped: 'dzE' });
    await mine.run('devices');
    expect(mine.out.join('')).not.toContain('\u001b');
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
    disk.set('plan', bytes([line('one.key', 'one'), JSON.stringify({ vault: 'work', path: 'x', name: 'three', group: 'g', about: 'why' })].join('\n')));
    mine.out.length = 0;
    expect(await mine.run('import', 'plan', '--vault', 'personal')).toBe(0);
    expect(mine.out).toEqual(['unchanged\tone', 'other-vault work\tthree']);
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
    ...holdingContext, transport, site: 's', keychain, deviceLabel: 'c', stdoutIsTerminal,
    print: (text) => void lines.push(text), printError: () => undefined, writeOut: async (value) => void lines.push(new TextDecoder().decode(value)),
    ask: async () => lines.find((line) => parseRecoveryKey(line) !== undefined), askHidden: async () => 'v4lue',
    readStdin: async () => bytes(''), readFile: async () => undefined, writeNewFile: async () => true, wait: async () => undefined,
  });
  await runVaultCommand(context(true), withKeyFlag(['create']));
  await runVaultCommand(context(true), ['set', 'a']);
  expect(await runVaultCommand(context(false), ['get', 'a'])).not.toBe(0);
  expect(lines).not.toContain('v4lue');
  expect(await runVaultCommand(context(false), ['get', 'a', '--stdout'])).toBe(0);
  expect(lines).toContain('v4lue');
});
