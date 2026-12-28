const LONGEST = 100;
/* Names Windows gives to devices, with any extension. */
const DEVICE = /^(con|prn|aux|nul|com\d|lpt\d)(\.|$)/i;

/* The name of an entry is any text; as a file it must stay in its folder. */
export const safeFileName = (name: string): string => {
  const plain = name
    .normalize('NFC')
    .replace(/[^\p{L}\p{M}\p{N}._ -]/gu, '_')
    .slice(0, LONGEST)
    .replace(/^[. ]+|[. ]+$/g, '_');
  return plain === '' || DEVICE.test(plain) ? `_${plain}` : plain;
};
