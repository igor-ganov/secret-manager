import { z } from 'zod';
import { ENTRY_KINDS } from '../../features/vault/client/vault-entry.ts';
import type { Result } from '../../features/result/result.ts';

const text = z.string().trim().min(1);

/* Strict: a field nobody expects may be a value, which has no place here. */
const planLine = z.strictObject({
  vault: text,
  path: text,
  name: text,
  group: text,
  about: text,
  kind: z.enum(ENTRY_KINDS).default('file'),
  login: text.optional(),
  address: text.optional(),
  expires: text.optional(),
});

export type PlannedEntry = z.infer<typeof planLine>;

const parseLine = (line: string): PlannedEntry | undefined => {
  try {
    return planLine.safeParse(JSON.parse(line)).data;
  } catch {
    return undefined;
  }
};

/* One JSON object per line. Mistakes are named by line number only. */
export const parseImportPlan = (content: string, vault: string): Result<readonly PlannedEntry[]> => {
  const lines = content.split(/\r?\n/).map((line, index) => ({ line, number: index + 1 })).filter(({ line }) => line.trim() !== '');
  const parsed = lines.map(({ line, number }) => ({ number, entry: parseLine(line) }));
  const broken = parsed.find(({ entry }) => entry === undefined);
  if (broken !== undefined) {
    return { ok: false, error: `The plan is wrong in line ${broken.number}: vault, path, name, group and about are required, and nothing else but kind, login, address, expires.` };
  }
  const entries = parsed.flatMap(({ entry }) => (entry?.vault === vault ? [entry] : []));
  return new Set(entries.map(({ name }) => name)).size === entries.length
    ? { ok: true, value: entries }
    : { ok: false, error: 'Two lines of the plan have the same name.' };
};
