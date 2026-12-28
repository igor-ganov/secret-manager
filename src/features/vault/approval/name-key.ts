/* The same for names that a person takes for the same one: letters in another
   case or in a compatible form, such as full width. */
export const nameKeyOf = (label: string): string => label.normalize('NFKC').toLowerCase();
