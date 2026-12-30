import { describe, expect, test } from 'bun:test';
import { decodeAnswer, decodeAsk, encodeAnswer, encodeAsk, type Answer, type Ask } from './approval-messages.ts';

const who = { program: 'assistant', reason: 'deploy "x" \u{1F511}', askedAt: 1_790_000_000_000 } as const;
const entry = {
  name: 'router', kind: 'password', group: 'home', description: 'admin page', login: 'admin', value: Uint8Array.from([0, 255, 10]),
} as const;
const bytes = (value: unknown) => new TextEncoder().encode(JSON.stringify(value));

const CHALLENGE = 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM';
const SERVICES = ['https://one.example/api', 'https://two.example'] as const;

const REQUEST = 'AbCdEfGhIjKlMnOpQrSt_-';
const signIn = { ...who, action: 'sign-in', codeChallenge: CHALLENGE, resources: SERVICES, permissions: [], hours: 24, request: REQUEST } as const;

const terminal = { ...who, action: 'terminal', computer: 'device-1', key: 'a'.repeat(64), login: 'b'.repeat(64) } as const;
const owner = { kind: 'terminal', account: 'account-1', device: 'device-2', key: 'd'.repeat(64) } as const;

const asks: readonly Ask[] = [
  { ...who, action: 'read', names: ['router', 'ключ'] },
  { ...who, action: 'list' },
  { ...who, action: 'save', entry },
  signIn,
  { ...signIn, resources: [], permissions: ['members.clients'], hours: 168, machine: CHALLENGE },
  { ...who, action: 'member-link', request: REQUEST },
  terminal,
  { ...terminal, pinned: 'c'.repeat(64) },
];
const answers: readonly Answer[] = [
  { kind: 'refused' },
  { kind: 'read', items: [{ asked: 'rooter', entry }, { asked: 'mail', refused: true }, { asked: 'big', tooLarge: true }] },
  { kind: 'list', items: [{ name: 'router', group: 'home', description: 'admin page', kind: 'password' }] },
  { kind: 'saved', name: 'router' },
  { kind: 'signed-in', code: 'one-time' },
  { kind: 'link-made' },
  owner,
];

describe('approval messages (design §2)', () => {
  test('every ask and answer comes back as it was', () => {
    expect(asks.map((ask) => decodeAsk(encodeAsk(ask)))).toEqual([...asks]);
    expect(answers.map((answer) => decodeAnswer(encodeAnswer(answer)))).toEqual([...answers]);
  });

  test('a field of a newer version is not an error', () => {
    expect(decodeAsk(bytes({ ...who, action: 'list', later: 1 }))).toEqual({ ...who, action: 'list' });
    expect(decodeAnswer(bytes({ kind: 'saved', name: 'x', later: 1 }))).toEqual({ kind: 'saved', name: 'x' });
  });

  test.each([
    ['no reason (AP-2.1)', { ...who, reason: '', action: 'list' }],
    ['no names', { ...who, action: 'read', names: [] }],
    ['an unknown action', { ...who, action: 'remove', names: ['x'] }],
    ['a value that is not base64url', { ...who, action: 'save', entry: { ...entry, value: '%' } }],
    ['no object', 'x'],
  ])('refuses an ask with %s', (_name, message) => {
    expect(decodeAsk(bytes(message))).toBeUndefined();
  });

  test('what the owner reads has a limit, and a saved entry no field the phone cannot show', () => {
    const fits = { ...who, program: 'p'.repeat(100), reason: 'r'.repeat(500), action: 'read', names: Array.from({ length: 50 }, () => 'n'.repeat(200)) };
    expect(decodeAsk(bytes(fits))).toBeDefined();
    const wrong = [
      { ...fits, program: 'p'.repeat(101) }, { ...fits, reason: 'r'.repeat(501) }, { ...fits, names: ['n'.repeat(201)] }, { ...fits, names: [...fits.names, 'n'] },
      { ...who, action: 'save', entry: { ...entry, value: 'eA', hidden: 'x' } },
      { ...who, action: 'save', entry: { ...entry, value: 'eA', name: 'n'.repeat(201) } },
    ];
    expect(wrong.map((message) => decodeAsk(bytes(message)))).toEqual(wrong.map(() => undefined));
    expect(decodeAnswer(bytes({ kind: 'read', items: [{ asked: 'x', entry: { ...entry, value: 'eA', later: 1 } }] }))).toBeDefined();
  });

  test.each([
    ['neither a service nor a permission', { resources: [] }],
    ['no list of permissions', { permissions: undefined }],
    ['the same permission twice', { permissions: ['members.clients', 'members.clients'] }],
    ['a permission with other characters', { permissions: ['Members clients'] }],
    ['more than 10 permissions', { permissions: [...'abcdefghijk'] }],
    ['no lifetime', { hours: undefined }],
    ['no hour', { hours: 0 }],
    ['more than a week', { hours: 169 }],
    ['half an hour', { hours: 0.5 }],
    ['no id of the request', { request: undefined }],
    ['an id of another length', { request: REQUEST.slice(1) }],
    ['a computer that is not a hash', { machine: 'laptop' }],
    ['more than 20 services', { resources: Array.from({ length: 21 }, (_, at) => `https://s${at}.example`) }],
    ['the same service twice', { resources: ['https://one.example', 'https://one.example'] }],
    ['an address that is not https', { resources: ['http://one.example'] }],
    ['a user in the address', { resources: ['https://one.example@two.example'] }],
    ['a port', { resources: ['https://one.example:8443'] }],
    ['a query', { resources: ['https://one.example/?next=x'] }],
    ['an empty query', { resources: ['https://one.example/api?'] }],
    ['a fragment', { resources: ['https://one.example/#x'] }],
    ['an address a parser would write in another way', { resources: ['https://ONE.example/a/../b'] }],
    ['letters that only look like others', { resources: ['https://\u043Ene.example'] }],
    ['an address that is too long', { resources: [`https://one.example/${'a'.repeat(200)}`] }],
    ['a challenge of another length', { codeChallenge: CHALLENGE.slice(1) }],
    ['a challenge with other characters', { codeChallenge: `${CHALLENGE.slice(1)}=` }],
  ])('refuses a sign-in with %s (AP-6.2)', (_name, wrong) => {
    expect(decodeAsk(bytes({ ...signIn, ...wrong }))).toBeUndefined();
  });

  test('a field of a later version changes nothing in a sign-in (design §2)', () => {
    expect(decodeAsk(bytes({ ...signIn, later: 2 }))).toEqual(decodeAsk(bytes(signIn)));
    expect(decodeAsk(bytes(signIn))).toBeDefined();
  });

  test('a link for a member carries the id of the request and no words about the member (AP-7.1)', () => {
    expect(decodeAsk(bytes({ ...who, action: 'member-link', request: 'short' }))).toBeUndefined();
    expect(decodeAsk(bytes({ ...who, action: 'member-link', request: REQUEST, member: 'Anna' }))).toEqual({ ...who, action: 'member-link', request: REQUEST });
  });

  test.each([
    ['no computer', { computer: undefined }],
    ['a computer id with other characters', { computer: 'my laptop' }],
    ['a short key', { key: 'a'.repeat(63) }],
    ['a key in capitals', { key: 'A'.repeat(64) }],
    ['no login', { login: undefined }],
    ['a pin that is not a hash', { pinned: 'yes' }],
  ])('refuses a computer for the terminal with %s (AP-9.1)', (_name, wrong) => {
    expect(decodeAsk(bytes({ ...terminal, ...wrong }))).toBeUndefined();
  });

  test('refuses an owner whose key, account or device is not one (AP-9.4)', () => {
    const wrong = [{ key: 'd' }, { account: '' }, { device: 'a b' }, { key: undefined }];
    expect(wrong.map((one) => decodeAnswer(bytes({ ...owner, ...one })))).toEqual(wrong.map(() => undefined));
  });

  test('refuses an answer to a sign-in without a code', () => {
    expect(decodeAnswer(bytes({ kind: 'signed-in', code: '' }))).toBeUndefined();
    expect(decodeAnswer(bytes({ kind: 'signed-in', code: 'c'.repeat(2_001) }))).toBeUndefined();
  });

  test('refuses an answer of an unknown kind, an item without an outcome and broken JSON', () => {
    expect(decodeAnswer(bytes({ kind: 'granted' }))).toBeUndefined();
    expect(decodeAnswer(bytes({ kind: 'read', items: [{ asked: 'x' }] }))).toBeUndefined();
    expect(decodeAnswer(bytes({ kind: 'read', items: [{ asked: 'x', refused: false }] }))).toBeUndefined();
    expect(decodeAnswer(new TextEncoder().encode('{'))).toBeUndefined();
  });
});
