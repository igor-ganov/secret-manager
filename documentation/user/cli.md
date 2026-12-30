# Console utility (`secret`)

A Windows program that acts for your account on the same server as the web site
and the bot. It never asks for a password or a token: it asks the account owner —
you — to approve it on the web site.

## Install

- **Installer** — download and run
  [secret-setup.exe](https://github.com/igor-ganov/secret-manager/releases/latest/download/secret-setup.exe).
  It installs for the current user (no administrator prompt) into
  `%LOCALAPPDATA%\Programs\secret-manager`, adds that folder to your PATH and creates
  a Start menu entry plus an uninstaller (*Settings → Apps → Secret manager CLI*).
  Open a **new** terminal afterwards: `secret` works from any folder.
- **Portable** — download
  [secret.exe](https://github.com/igor-ganov/secret-manager/releases/latest/download/secret.exe)
  and run it from wherever you put it. Same program, nothing is registered.

Windows SmartScreen may warn about an unsigned program the first time; choose
*More info → Run anyway*.

## Why an interactive mode

Terminals and shells remember what you type. A secret passed as an argument ends
up in PowerShell history, `doskey` buffers and terminal scrollback. The utility is
therefore built to be **started and typed into**:

```text
> secret
Interactive session. Type help for commands, exit to leave.
secret> set db-password
Value for db-password: ▌        ← nothing is echoed while you type
Saved “db-password”.
https://<server>/s/…
curl -X POST https://<server>/s/…
Valid for 5 minutes, opens once.
secret> exit
```

Values entered at the hidden prompt never appear on screen or in any history.
Ctrl+C during a hidden prompt aborts without printing what was typed. If you type
the value inline anyway (`set db-password hunter2`), the line is overwritten with
`set db-password ••••` the moment you press Enter and is not recalled by the arrow
keys.

## First run: link the device

```text
> secret login
Open this link if the browser did not open by itself:
https://<server>/#link=…
Waiting for the browser to come back. If it does not, type the code shown on the page.
Code: ▌
Logged in as My account (…). Config: C:\Users\you\AppData\Roaming\secret-manager\config.json
```

The utility opens the link in your browser at once (the server address is built
in; `login <url>` points it elsewhere). The page asks for your passkey only if the
browser is not signed in yet, approves the device, and sends the browser back to
the utility (a loopback address on this machine), where a page shows the short
fallback code; `login` finishes on its own. If that return does not happen — the
link was opened on another device, or the browser blocked it — the same code is on
the site's page: type it at the `Code:` prompt. The code is useless without the
secret the utility holds, so it can be read out loud.

The token is stored in that config file; `secret logout` removes it and revokes it
on the server. Requests expire after 10 minutes. Set `SECRET_MANAGER_NO_BROWSER=1`
to keep the utility from launching a browser (the link is always printed).

## Commands

Inside the session or as arguments (`secret <command> …`):

| Command               | Effect                                                        |
| --------------------- | ------------------------------------------------------------- |
| `share [value]`       | One-time link to a value that is not saved                    |
| `share --file <path>` | One-time link to a file of up to 100 MiB                      |
| `fetch <link> [-o <path>]` | Open a one-time link: save a file, or pipe a text value  |
| `set <key> [value]`   | Save the pair and print a one-time link                       |
| `get <key>`           | Print only the stored value (capture it: `$v = secret get k`) |
| `link <key>`          | Fresh one-time link to a stored value                         |
| `list`                | Saved keys, one per line                                      |
| `rm <key> [-y]`       | Delete a key; asks first unless `-y`                          |
| `ttl [minutes]`       | Show or set link lifetime (1, 5, 15, 30, 60, 1440)            |
| `login` / `logout`    | Link / unlink this device                                     |
| `whoami`              | Which account the device acts for                             |
| `mcp [server-url]`    | MCP server for AI assistants over stdio, see [mcp.md](mcp.md) |
| `help`, `exit`        |                                                               |

When `[value]` is omitted it is asked for hidden. When it is `-` it is read from
standard input, so files and pipes work without touching the command line:

```powershell
Get-Content .\cert.pem -Raw | secret set tls-cert -
```

Values with spaces inside the session go in quotes: `set note "two words"`.

## Files

```text
> secret share --file .\backup.sql
Uploading backup.sql: 0% of 42.3 MiB
Uploading backup.sql: 18% of 42.3 MiB
…
Uploading backup.sql: 100% of 42.3 MiB
https://<server>/s/…
curl -X POST -OJ https://<server>/s/…
Valid for 5 minutes, opens once.
```

`share --file` sends a file of up to 100 MiB in 8 MiB parts and prints the same
three lines as `share`; progress goes to stderr, so `$link = secret share --file x`
captures only the link lines. The link lives as long as your **ttl** setting and
downloads exactly once; the file is then deleted from the server. Missing, empty
or larger files are refused before anything is sent (exit 64).

`fetch` opens a link someone gave you; it needs no login and works with links
from any server:

| Link holds | Without `-o`                                              | With `-o <path>`     |
| ---------- | --------------------------------------------------------- | -------------------- |
| a file     | saved in the current folder under its own name; an existing file is never overwritten (`report (1).pdf`) | saved to `<path>` |
| text       | printed, but **only** when the output is piped or redirected (`secret fetch <link> \| clip`) | written to `<path>` |

On a terminal, `fetch` refuses to print a text secret onto the screen and exits
64 **before** opening the link, so it stays valid. The recipient without the
utility runs `curl -X POST -OJ <link>`, which also keeps the file name.

## Piped use and scripts

Without a terminal (input redirected) prompts are not printed and every prompt,
hidden or not, reads the next input line — so the same commands can be scripted.

Exit codes: `0` done, `1` the server rejected the request, `2` not linked, token
rejected or approval expired, `64` usage error.

## Building

```sh
bun run build:cli                                        # → dist/secret.exe
SECRET_MANAGER_URL=https://<server> bun run build:cli    # bake in the server URL
bun run build:installer                                  # → dist/secret-setup.exe (Inno Setup 6)
```

`SECRET_MANAGER_URL` (environment) and `SECRET_MANAGER_CONFIG` (config file path)
also work at run time.

## Vault

The vault keeps passwords, keys and files encrypted on your devices; the server never sees a readable part of them.
It opens only for its owner, after signing in through the personal SSO.

A computer does not get the key of the vault. It asks, the phone shows which computer and program asks, for what and why,
and you confirm with your finger. Only the computer that asked can open the answer.

### Connecting a computer

```text
> secret vault login
> secret vault connect
Open the request of "ThinkPad X1" on the phone; then both show the same code. …
Code: 123 456
Confirm on the phone only if it shows the same code. …
This computer is connected: it can ask, and the owner answers on the phone.
```

The phone gets a notification. Open it, compare the six digits with those on the computer, and confirm with your finger.
**If the codes differ, or the phone shows none, do not confirm**: somebody may stand in between. Run
`secret vault connect --cancel` and start again: it also ends a connection that is made already. An assistant that connects a computer for you must tell you the code.

- The computer has to be running `connect` while you confirm. If it does not answer, the phone says so.
- The name on the phone is the model of the computer, or its host name; `--name <name>` gives another one. A name that a
  connected computer has already is refused.
- `connect` can be stopped and run again at any time, it goes on where it was. `--no-wait` does one step and ends with exit
  code 4 while there is no answer.
- A request ends after a day. If it was opened on the phone twice at the same moment, it is dropped, and the command says so.
- If it says that the answer does not belong to the code, nothing was kept, but somebody has your sign-in or the server is
  not to be trusted: look at the connected computers on the phone.

### Asking

| Command | What it does |
| --- | --- |
| `secret vault ask <name>… --why <text> --out <folder>` | asks for one or several entries; each value becomes a file in the folder |
| `secret vault ask --list --why <text>` | names, groups and descriptions, never values |
| `secret vault save <name> --why <text> [--file <file> \| --stdin] [--about <text>] [--group <group>] …` | asks to save a new entry, or a new value of an old one |
| `secret vault sign-in <service>… --challenge <S256> --why <text> (--out <file> \| --stdout)` | asks for a sign-in for a program; the program gets a one-time code |
| `secret vault member-link --request <id> --why <text>` | asks the owner to make a link for a member's new device; the link is shown to him only |
| `secret vault terminal --computer <id> --key <hex> --login <hex> --why <text>` | for the program of a remote terminal: asks the owner to connect this computer to it |
| `secret vault answer <request> [--out <path> \| --stdout]` | collects an answer later; without a request it lists those that wait |
| `secret vault withdraw <request>` | takes a request back |
| `secret vault get <name> --why <text> [--out <file> \| --stdout]` | one value |
| `secret vault list --why <text> [--group <group>]`, `set <name> --why <text> …` | the same as `ask --list` and `save` |
| `secret vault devices` | who can open the vault, and which computers can ask |
| `secret vault login`, `logout` | sign in through the browser, or forget the sign-in |

- `sign-in` names 1 to 20 services by their https addresses. The program makes a PKCE verifier, keeps it, and gives only its
  S256 challenge; the code is useless without the verifier and has to be redeemed at the identity provider within minutes.
- `member-link` takes the id of a request the program has left at the identity provider. The phone asks the provider whose
  account it is; exit code 0 says that the owner has made the link, which this computer never sees.
- `terminal` prints one line of JSON when the owner has connected the computer: `account`, `device` and `key`, the owner's
  device that this computer may trust. `--pinned <hex>` says that it trusts one already. A new request of this kind takes
  the place of the one before.
- An option may be written as `--name=value` too, which also takes a value that begins with dashes.
- `--why` takes up to 500 characters, `--as` 100, one line each without hidden marks; one request names at most 50 entries.
- One computer can have 20 requests at a time; one that is closed counts for 10 minutes more.
- `--as <program>` says who asks, for example the name of an assistant. It is shown on the phone as it is given.
- `--no-wait` prints the id of the request and ends at once with exit code 4; `answer <request>` collects the answer.
  Without it the command waits, through a broken connection and a sleeping computer too. The id is printed on the error
  output, and a stopped command can be continued with `answer`.
- A request ends after 24 hours without an answer. **An answer waits for 10 minutes only**; then ask again.
- `ask` prints one line for each name, separated by tabs: `granted`, the name asked for, the name of the entry, the login,
  the file; or `refused` or `too-large` with the name. A `too-large` entry has to be asked for alone.
- A value is never shown unasked. The folder is made for you only (0700), every file too (0600). An existing file is never
  replaced: the new one gets a number, as in `mail (2)`; `get --out` fails instead.
- `save` changes only what you name. A new value for an existing entry keeps its description, group, login and kind.
- `--stdin` drops one line break at the end, as `echo` adds one; `--file` keeps every byte.

Exit codes of the vault:

| Code | Meaning |
| --- | --- |
| 0 | done, everything was granted |
| 1 | failed: no connection, a file that exists already, an answer that does not open |
| 2 | not signed in, or this computer is not connected (any more) |
| 3 | the owner refused |
| 4 | the owner has not answered yet |
| 5 | granted in part |
| 6 | the request ended without an answer that could be collected |
| 64 | wrong use, also a request without a reason or without a place for the values |

On Linux the links are kept by the Secret Service (GNOME Keyring, KWallet), which must be running and unlocked. The
utility waits for it for two minutes and then says so.

### A computer that holds the key of the vault

A computer connected with an earlier version holds the vault key, so every program on it can read everything. It says so
each time it is used. `secret vault give-up-key` connects it the new way and, once that works, removes the key. Until then
its commands work without a request:

| Command | What it does |
| --- | --- |
| `secret vault give-up-key [--no-wait]` | from now on this computer only asks |
| `secret vault describe <name> …`, `rm <name>` | change the details, or delete |
| `secret vault import <plan> --vault <vault>` | save many files by a plan without values |
| `secret vault export <file>` | a sealed copy of everything; asks for the recovery key and proves that the copy opens with it, without the server or the SSO |

`give-up-key` deletes the key of this computer here and on the server. It does not change the key of the vault: a copy that a
program, a backup or a person took from this computer earlier stays valid and still opens the vault. If you have reason to
think so, replace the passwords themselves.

`import` names each line it left out, also those meant for another vault, and fails unless the rest is saved.
`secret vault open-export <file> [<name> --out <file>]` lists such a copy, or takes one value out of it, on any computer.

For the day no phone is left, these still work, but only with `--holds-vault-key`:

| Command | What it does |
| --- | --- |
| `secret vault create` | make the vault; shows the recovery key once, to be written on paper |
| `secret vault create --recovery-on-phone` | the same without showing the key: it waits in the vault, to be read on the phone and written on paper |
| `secret vault recover` | connect a computer with the recovery key from the paper |
| `secret vault approve [<fingerprint>]` | let in a phone that signed in and waits; it shows the same fingerprint, five groups of four characters |
| `secret vault pair` | connect a phone: shows a code to scan, valid for 5 minutes and one phone |

`create` and `pair` work only in a terminal window: what they show opens the vault, so no program may record it.
