const WITH_VALUE = ['group', 'about', 'login', 'address', 'expires', 'kind', 'file', 'out', 'vault', 'why', 'as', 'name', 'challenge', 'permission', 'hours', 'request', 'machine', 'computer', 'key', 'pinned'] as const;
const FLAGS = ['stdin', 'stdout', 'recovery-on-phone', 'holds-vault-key', 'list', 'no-wait', 'cancel'] as const;

type ValueOption = (typeof WITH_VALUE)[number];
type FlagOption = (typeof FLAGS)[number];

export type VaultArgs = {
  readonly names: readonly string[];
  readonly options: Readonly<Partial<Record<ValueOption, string>>>;
  readonly flags: ReadonlySet<FlagOption>;
};

const optionOf = <T extends string>(known: readonly T[], word: string): T | undefined =>
  known.find((name) => word === `--${name}`);

/* `--why=text`: a value that may itself begin with dashes, as a program passes it. */
const assignedOf = (word: string): readonly [ValueOption, string] | undefined => {
  const at = word.indexOf('=');
  const option = at < 0 ? undefined : optionOf(WITH_VALUE, word.slice(0, at));
  return option === undefined ? undefined : [option, word.slice(at + 1)];
};

/* `undefined` for anything not understood: the caller explains the usage and
   does not repeat the words, one of which may be a password. */
export const parseVaultArgs = (words: readonly string[]): VaultArgs | undefined => {
  const names: string[] = [];
  const options: Partial<Record<ValueOption, string>> = {};
  const flags = new Set<FlagOption>();
  const rest = words.values();
  for (const word of rest) {
    const option = optionOf(WITH_VALUE, word);
    const flag = optionOf(FLAGS, word);
    const assigned = assignedOf(word);
    if (assigned !== undefined) {
      options[assigned[0]] = assigned[1];
    } else if (option !== undefined) {
      const { value, done } = rest.next();
      if (done === true || value.startsWith('--')) {
        return undefined;
      }
      options[option] = value;
    } else if (flag !== undefined) {
      flags.add(flag);
    } else if (word.startsWith('--')) {
      return undefined;
    } else {
      names.push(word);
    }
  }
  return { names, options, flags };
};
