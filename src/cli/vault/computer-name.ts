/* What the maker calls it, on Linux. */
const MODEL = '/sys/class/dmi/id/product_name';
/* Left in by makers who did not fill it in. */
const NO_MODEL = /^(|to be filled .*|default string|system product name|system version|not (applicable|specified|available)|none|unknown|o\.?e\.?m\.?)$/i;

type Sources = { readonly read: (path: string) => Promise<string>; readonly hostname: string };

/* The name a computer gets on the phone unless its user gives another. */
export const computerNameOf = async ({ read, hostname }: Sources): Promise<string> => {
  const model = (await read(MODEL).catch(() => '')).trim();
  return NO_MODEL.test(model) ? hostname : model;
};
