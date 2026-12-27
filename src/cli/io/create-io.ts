import type { ConsoleIo } from './console-io.ts';
import { createConsoleIo } from './create-console-io.ts';
import { createLineIo } from './create-line-io.ts';
import { createLineReader, type LineReader } from './create-line-reader.ts';

/* Opening the stream takes input away from a command that reads a value from
   standard input itself, so it waits for the first question. */
const readLinesWhenAsked = (): LineReader => {
  let reader: LineReader | undefined;
  return () => (reader ??= createLineReader(Bun.stdin.stream()))();
};

export const createIo = (): ConsoleIo =>
  process.stdin.isTTY
    ? createConsoleIo({ stdin: process.stdin, stdout: process.stdout, stderr: process.stderr })
    : createLineIo({ nextLine: readLinesWhenAsked(), stdout: process.stdout, stderr: process.stderr });
