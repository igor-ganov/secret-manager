/* Text from elsewhere may hold control characters that steer the terminal. */
export const tableRow = (cells: readonly string[]): string => cells.map((cell) => cell.replace(/\p{Cc}/gu, ' ')).join('\t');
