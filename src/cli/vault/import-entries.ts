import { randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import type { createVaultClient } from '../../features/vault/client/create-vault-client.ts';
import type { VaultEntry } from '../../features/vault/client/vault-entry.ts';
import type { PlannedEntry } from './import-plan.ts';

type Bytes = Uint8Array<ArrayBuffer>;
type Client = Pick<ReturnType<typeof createVaultClient>, 'open' | 'update'>;

export type ImportResult = 'saved' | 'unchanged' | 'no-file' | 'empty' | 'too-large' | 'refused' | 'failed' | 'not-verified';
export type ImportReport = readonly { readonly name: string; readonly result: ImportResult }[];

export const MAX_VALUE = 1024 * 1024;

const digest = async (value: Bytes): Promise<string> => toBase64url(new Uint8Array(await crypto.subtle.digest('SHA-256', value)));

const entryOf = ({ name, group, about, kind, login, address, expires }: PlannedEntry, value: Bytes): VaultEntry => ({
  name, group, kind, value, description: about,
  ...(login === undefined ? {} : { login }),
  ...(address === undefined ? {} : { address }),
  ...(expires === undefined ? {} : { expires }),
});

/* Everything about the entry, so that a changed description counts too. */
const fingerprint = async ({ value, ...details }: VaultEntry): Promise<string> =>
  JSON.stringify([Object.entries(details).sort(([a], [b]) => a.localeCompare(b)), await digest(value)]);

const findByName = async (client: Client, name: string): Promise<VaultEntry | undefined> => {
  const view = await client.open();
  return view.kind === 'ok' ? view.entries.find(({ entry }) => entry.name === name)?.entry : undefined;
};

const importOne = async (client: Client, planned: PlannedEntry, value: Bytes | undefined): Promise<ImportResult> => {
  if (value === undefined) {
    return 'no-file';
  }
  if (value.byteLength === 0) {
    return 'empty';
  }
  if (value.byteLength > MAX_VALUE) {
    return 'too-large';
  }
  const entry = entryOf(planned, value);
  const wanted = await fingerprint(entry);
  const before = await findByName(client, entry.name);
  if (before !== undefined && (await fingerprint(before)) === wanted) {
    return 'unchanged';
  }
  const newId = randomBase64url(12);
  const { kind } = await client.update((entries) => [
    { kind: 'put', entryId: entries.find(({ entry: { name } }) => name === entry.name)?.entryId ?? newId, entry },
  ]);
  if (kind !== 'ok') {
    return 'refused';
  }
  /* Fetched again and opened: only what comes back whole is called saved. */
  const after = await findByName(client, entry.name);
  return after !== undefined && (await fingerprint(after)) === wanted ? 'saved' : 'not-verified';
};

/* A failure belongs to its entry: the others go on, and the report stays whole. */
const attempt = async (client: Client, readFile: (path: string) => Promise<Bytes | undefined>, planned: PlannedEntry): Promise<ImportResult> => {
  try {
    return await importOne(client, planned, await readFile(planned.path));
  } catch {
    return 'failed';
  }
};

/* One after another: each save builds on the state the one before left. */
export const importEntries = async (
  client: Client,
  readFile: (path: string) => Promise<Bytes | undefined>,
  plan: readonly PlannedEntry[],
): Promise<ImportReport> => {
  const report: { readonly name: string; readonly result: ImportResult }[] = [];
  for (const planned of plan) {
    report.push({ name: planned.name, result: await attempt(client, readFile, planned) });
  }
  return report;
};
