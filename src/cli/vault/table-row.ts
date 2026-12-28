/* Text from elsewhere may hold characters that steer the terminal, or that
   nobody sees and that make one name look like another. */
export const tableRow = (cells: readonly string[]): string => cells.map((cell) => cell.replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Default_Ignorable_Code_Point}]/gu, ' ')).join('\t');
