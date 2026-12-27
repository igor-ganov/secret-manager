import type { VaultEntry } from '../../src/features/vault/client/vault-entry.ts';

const text = (value: string): Uint8Array<ArrayBuffer> => new TextEncoder().encode(value);

/* Made-up entries only: they are committed and shown in screenshots. */
export const SAMPLE_ENTRIES: readonly VaultEntry[] = [
  { name: 'Example mail', kind: 'password', group: 'Home', description: 'Mailbox for bills and tickets', login: 'someone@example.test', address: 'https://mail.example.test', value: text('correct-horse-battery-9') },
  { name: 'Библиотека', kind: 'password', group: 'Home', description: 'Читательский билет, продление книг', login: 'reader-42', value: text('пароль "с кавычками" \\ и 🔑') },
  { name: 'Home router', kind: 'password', group: 'Home', description: 'Administrator page of the router', login: 'admin', address: 'http://router.example.test', value: text('blue-kettle-71') },
  { name: 'Demo database', kind: 'password', group: 'Projects', description: 'Read-only user of the demo database', login: 'demo_reader', expires: '2027-06-30', value: text('S4mple!value') },
  { name: 'Demo signing key', kind: 'key', group: 'Projects', description: 'Signs builds of the demo application', value: text('-----BEGIN EXAMPLE-----\r\nbWFkZSB1cA\r\n-----END EXAMPLE-----\n') },
  { name: 'Demo certificate', kind: 'file', group: 'Projects', description: 'Binary file, not text', value: Uint8Array.from({ length: 700 }, (_, index) => (index * 7 + 128) % 256) },
  { name: 'Alarm note', kind: 'note', group: '', description: '', value: text('Panel is behind the coats.\nArm it before leaving.') },
];
