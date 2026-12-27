const COMMANDS: Readonly<Record<string, (url: string) => readonly string[]>> = {
  /* Not `cmd /c start`: the shell would run what follows an `&` in the address. */
  win32: (url) => ['rundll32', 'url.dll,FileProtocolHandler', url],
  darwin: (url) => ['open', url],
};

const fallback = (url: string): readonly string[] => ['xdg-open', url];

export const browserCommand = (url: string, platform: string): readonly string[] => (COMMANDS[platform] ?? fallback)(url);

/* Best effort: the url is printed as well, so a failure here only costs a
   copy-and-paste. */
export const openBrowser = async (url: string, platform: string = process.platform): Promise<boolean> => {
  try {
    const child = Bun.spawn([...browserCommand(url, platform)], { stdin: 'ignore', stdout: 'ignore', stderr: 'ignore' });
    return (await child.exited) === 0;
  } catch {
    return false;
  }
};
