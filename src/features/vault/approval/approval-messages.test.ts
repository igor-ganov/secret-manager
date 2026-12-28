import { describe, expect, test } from 'bun:test';
import { decodeAnswer, decodeAsk, encodeAnswer, encodeAsk, type Answer, type Ask } from './approval-messages.ts';

const who = { program: 'assistant', reason: 'deploy "x" \u{1F511}', askedAt: 1_790_000_000_000 } as const;
const entry = {
  name: 'router', kind: 'password', group: 'home', description: 'admin page', login: 'admin', value: Uint8Array.from([0, 255, 10]),
} as const;
const bytes = (value: unknown) => new TextEncoder().encode(JSON.stringify(value));

const asks: readonly Ask[] = [
  { ...who, action: 'read', names: ['router', 'ключ'] },
  { ...who, action: 'list' },
  { ...who, action: 'save', entry },
];
const answers: readonly Answer[] = [
  { kind: 'refused' },
  { kind: 'read', items: [{ asked: 'rooter', entry }, { asked: 'mail', refused: true }, { asked: 'big', tooLarge: true }] },
  { kind: 'list', items: [{ name: 'router', group: 'home', description: 'admin page', kind: 'password' }] },
  { kind: 'saved', name: 'router' },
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

  test('refuses an answer of an unknown kind, an item without an outcome and broken JSON', () => {
    expect(decodeAnswer(bytes({ kind: 'granted' }))).toBeUndefined();
    expect(decodeAnswer(bytes({ kind: 'read', items: [{ asked: 'x' }] }))).toBeUndefined();
    expect(decodeAnswer(bytes({ kind: 'read', items: [{ asked: 'x', refused: false }] }))).toBeUndefined();
    expect(decodeAnswer(new TextEncoder().encode('{'))).toBeUndefined();
  });
});
