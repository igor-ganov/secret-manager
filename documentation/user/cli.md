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

| Command | What it does |
| --- | --- |
| `secret vault login`, `logout` | sign in through the browser, or forget the sign-in |
| `secret vault create` | make the vault; shows the recovery key once, to be written on paper |
| `secret vault create --recovery-on-phone` | the same without showing the key: it waits in the vault, to be read on the phone and written on paper |
| `secret vault recover` | connect a computer with the recovery key from the paper |
| `secret vault approve [<fingerprint>]` | let in a phone that signed in and waits; it shows the same fingerprint |
| `secret vault pair` | connect a phone: shows a code to scan, valid for 5 minutes and one phone |
| `secret vault devices` | who can open the vault |
| `secret vault list [--group <group>]` | names, groups and descriptions, never values |
| `secret vault get <name> [--out <file> \| --stdout]` | one value |
| `secret vault set <name> [--file <file> \| --stdin] [--about <text>] [--group <group>]` | save a value, typed hidden by default |
| `secret vault describe <name> …`, `rm <name>` | change the details, or delete |
| `secret vault import <plan> --vault <vault>` | save many files by a plan without values |
| `secret vault export <file>` | a sealed copy of everything; asks for the recovery key and proves that the copy opens with it, without the server or the SSO |
| `secret vault open-export <file> [<name> --out <file>]` | list such a copy, or take one value out of it |

`--stdin` drops one line break at the end, as `echo` adds one; `--file` keeps every byte.
`import` names each line it left out, also those meant for another vault, and fails unless the rest is saved.

`create` and `pair` work only in a terminal window: what they show opens the vault, so no program may record it.
