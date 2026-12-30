/* How the terminal writes a computer, an account or a device, and a key or a hash (AP-9.1). */
export const isTerminalId = (text: string): boolean => /^[\w-]{1,64}$/.test(text);

export const isHex32 = (text: string): boolean => /^[0-9a-f]{64}$/.test(text);
