/* The address comes from a client and the server calls it: only the services the
   phone's library uses, never any other host. */
const HOSTS: ReadonlySet<string> = new Set(['fcm.googleapis.com']);

export const isPushEndpoint = (text: string): boolean => {
  if (!URL.canParse(text)) {
    return false;
  }
  const { protocol, hostname, port, username, password } = new URL(text);
  return protocol === 'https:' && HOSTS.has(hostname) && port === '' && username === '' && password === '';
};
