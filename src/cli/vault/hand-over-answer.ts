import { join } from 'node:path';
import type { Answer, ReadItem } from '../../features/vault/approval/approval-messages.ts';
import type { VaultEntry } from '../../features/vault/client/vault-entry.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import { safeFileName } from './safe-file-name.ts';
import type { Destination, SentAsk } from './sent-asks.ts';
import { tableRow } from './table-row.ts';

type Bytes = Uint8Array<ArrayBuffer>;
type Granted = { readonly asked: string; readonly entry: VaultEntry };

/* `kept`: the values did not reach their place, so the answer must stay. */
export type HandedOver = { readonly outcome: Outcome; readonly kept: boolean };

const REFUSED = failed('The owner refused.', EXIT.refused);
const PARTLY = failed('Not everything was granted.', EXIT.partial);
const NO_PLACE = failed('That file exists already or cannot be written. The answer waits for 10 minutes: repeat with another --out.', EXIT.rejected);
const ODD = failed('The answer does not fit the request. Ask again.', EXIT.rejected);

const done = (outcome: Outcome): HandedOver => ({ outcome, kept: false });
const isGranted = (item: ReadItem): item is Granted => 'entry' in item;

/* An existing file is never replaced. One with the same bytes is from a run
   that was stopped before it could tell the server. */
const writeAt = async ({ writeNewFile, readFile }: VaultCommandContext, path: string, value: Bytes): Promise<boolean> => {
  if (await writeNewFile(path, value)) {
    return true;
  }
  const there = await readFile(path);
  return there !== undefined && Buffer.from(there).equals(value);
};

const writeInto = async (context: VaultCommandContext, folder: string, name: string, value: Bytes, attempt = 1): Promise<string | undefined> => {
  if (attempt > 100) {
    return undefined;
  }
  const path = join(folder, attempt === 1 ? name : `${name} (${attempt})`);
  return (await writeAt(context, path, value)) ? path : writeInto(context, folder, name, value, attempt + 1);
};

const resultOf = (items: readonly ReadItem[]): Outcome => {
  const granted = items.filter(isGranted).length;
  if (granted === items.length && granted > 0) {
    return succeeded;
  }
  return items.every((item) => 'refused' in item) ? REFUSED : PARTLY;
};

/* One line for each name asked for; the values go into files only. */
const intoFolder = async (context: VaultCommandContext, folder: string, items: readonly ReadItem[]): Promise<HandedOver> => {
  if (items.some(isGranted) && !(await context.makeFolder(folder))) {
    return { outcome: NO_PLACE, kept: true };
  }
  const written: string[] = [];
  for (const item of items) {
    if (isGranted(item)) {
      const path = await writeInto(context, folder, safeFileName(item.asked), item.entry.value);
      if (path === undefined) {
        return { outcome: NO_PLACE, kept: true };
      }
      written.push(tableRow(['granted', item.asked, item.entry.name, item.entry.login ?? '', path]));
    } else {
      written.push(tableRow(['refused' in item ? 'refused' : 'too-large', item.asked]));
    }
  }
  written.forEach(context.print);
  return done(resultOf(items));
};

const oneValue = async (context: VaultCommandContext, to: Exclude<Destination, { kind: 'folder' }>, items: readonly ReadItem[]): Promise<HandedOver> => {
  const granted = items.find(isGranted);
  if (granted === undefined) {
    return done(resultOf(items));
  }
  const { asked, entry } = granted;
  if (to.kind === 'file' && !(await writeAt(context, to.path, entry.value))) {
    return { outcome: NO_PLACE, kept: true };
  }
  if (to.kind === 'stdout') {
    await context.writeOut(entry.value);
  }
  if (entry.name !== asked) {
    context.printError(tableRow([`The owner chose another entry: ${entry.name}`]));
  }
  return done(resultOf(items));
};

/* The code is as good as a value: into its place, never on the screen. */
const oneCode = async (context: VaultCommandContext, to: Exclude<Destination, { kind: 'folder' }>, code: string): Promise<HandedOver> => {
  const value = new TextEncoder().encode(code);
  if (to.kind === 'stdout') {
    await context.writeOut(value);
    return done(succeeded);
  }
  return (await writeAt(context, to.path, value)) ? done(succeeded) : { outcome: NO_PLACE, kept: true };
};

export const handOverAnswer = async (context: VaultCommandContext, ask: SentAsk, answer: Answer, to: Destination | undefined): Promise<HandedOver> => {
  if (answer.kind === 'refused') {
    return done(REFUSED);
  }
  if (answer.kind === 'read' && ask.action === 'read' && to !== undefined) {
    return to.kind === 'folder' ? intoFolder(context, to.path, answer.items) : oneValue(context, to, answer.items);
  }
  if (answer.kind === 'list' && ask.action === 'list') {
    answer.items
      .filter(({ group }) => ask.group === undefined || group === ask.group)
      .map(({ group, name, kind, description }) => tableRow([group === '' ? '-' : group, name, kind, '', description]))
      .sort()
      .forEach(context.print);
    return done(succeeded);
  }
  if (answer.kind === 'saved' && ask.action === 'save') {
    context.print(tableRow(['saved', answer.name]));
    return done(succeeded);
  }
  if (answer.kind === 'signed-in' && ask.action === 'sign-in' && to !== undefined && to.kind !== 'folder') {
    return oneCode(context, to, answer.code);
  }
  if (answer.kind === 'link-made' && ask.action === 'member-link') {
    return done(succeeded);
  }
  if (answer.kind === 'terminal' && ask.action === 'terminal') {
    const { account, device, key } = answer;
    context.print(JSON.stringify({ account, device, key }));
    return done(succeeded);
  }
  return done(ODD);
};
