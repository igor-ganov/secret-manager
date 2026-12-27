import qrcode from 'qrcode-generator';

const MARGIN = 2;
/* Two rows of the code per line of text: upper half ink, lower half paper. */
const HALVES = { '11': ' ', '10': '\u2584', '01': '\u2580', '00': '\u2588' } as const;

/* Light squares are drawn, dark ones are left to the console's background, so
   the colours are set: a scanner needs dark on light in a light theme too. */
const paint = (line: string): string => `\u001b[97;40m${line}\u001b[0m`;

export const renderQr = (text: string): string => {
  const code = qrcode(0, 'L');
  code.addData(text);
  code.make();
  const size = code.getModuleCount();
  const dark = (row: number, column: number): '0' | '1' =>
    row >= 0 && column >= 0 && row < size && column < size && code.isDark(row, column) ? '1' : '0';
  const steps = Array.from({ length: size + 2 * MARGIN }, (_, index) => index - MARGIN);
  return steps
    .filter((_, index) => index % 2 === 0)
    .map((row) => paint(steps.map((column) => HALVES[`${dark(row, column)}${dark(row + 1, column)}`]).join('')))
    .join('\n');
};
