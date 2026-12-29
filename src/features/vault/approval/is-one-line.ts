/* Line ends, marks of direction or without a width, and letters that draw nothing: the phone shows a space for each of them (its
   `Shown.kt`), so the owner would read something else than was written (AP-8.2). */
const NOT_SEEN = /[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Default_Ignorable_Code_Point}\u2800]/u;

export const isOneLine = (text: string): boolean => !NOT_SEEN.test(text);
