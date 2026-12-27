import { expect, test } from 'bun:test';
import { join } from 'node:path';

test.each([15, 200_000])('a piped value of %d bytes arrives whole (V-3.4)', async (size) => {
  const child = Bun.spawn([process.execPath, join(import.meta.dir, 'print-stdin-length.fixture.ts')], {
    stdin: new Blob([new Uint8Array(size).fill(65)]), stdout: 'pipe', stderr: 'inherit',
  });
  expect(await new Response(child.stdout).text()).toBe(String(size));
});
