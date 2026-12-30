# Vault: a computer asks, the owner's finger answers — requirements

Status: asked for by the owner on 2026-12-28. Extends [the vault](../vault/requirements.md) and
[the phone application](../vault-android/requirements.md); V-2 and V-3 hold here too.

## Why

A connected computer used to hold the key of the whole vault, so every program on it, an assistant included, could take
any password unasked. A new computer could be connected only by typing the recovery key. Both end here: a computer holds
no vault key at all, and all the owner ever does is look at the phone and confirm.

## User stories

- As the owner I get a notification when a computer wants a password, see which one, who asks and why, and confirm or
  refuse with my finger.
- As the owner I connect a new computer by the same kind of confirmation, without typing or pasting anything.
- As an assistant working on the computer I ask for several entries in one request, wait, and go on by myself.
- As an assistant I save a new password into the vault by the same kind of request.
- As an assistant I ask for a sign-in of my own to some of the owner's services, and get one that ends by itself, without
  ever holding the owner's password, passkey or session.

## AP-1 Connecting a computer

- **AP-1.1** WHEN the user runs `secret vault connect` THE console SHALL register the computer as waiting, under its name,
  and SHALL need nothing else from the owner on the computer than a look at its screen.
- **AP-1.2** WHEN the owner opens the request on the phone THE phone and the computer SHALL show the same six-digit code, and
  different codes if anybody put another computer, another phone or another key in between. Searching for values that
  give the same code SHALL be impossible.
- **AP-1.3** WHEN the owner confirms with a fingerprint or the screen lock THE phone SHALL give the computer a link key of
  its own. The computer SHALL never receive the vault key.
- **AP-1.4** THE phone SHALL list the connected computers and other devices and SHALL disconnect one on request.

## AP-2 Asking

- **AP-2.1** A request SHALL name the action, the entries, the reason and the program that asks. A request without a
  reason SHALL be refused by the console.
- **AP-2.2** THE actions SHALL be: `read` entries, `list` names with groups and descriptions but no values, `save` a new
  or changed entry, `sign-in` to services of the owner (AP-6), `member-link` for a member of the identity provider (AP-7),
  `terminal` for this computer in the owner's remote terminal (AP-9).
- **AP-2.3** THE server SHALL see neither names, reasons nor values, only ids, sizes and times.
- **AP-2.4** A request SHALL end after 24 hours without an answer; the console SHALL be able to stop waiting and to
  collect the answer later by the id of the request.
- **AP-2.5** THE console SHALL keep the rule of V-4.3: a value goes to `--out <file>` or `--stdout`, never to the screen
  unasked.

## AP-3 Answering on the phone

- **AP-3.1** WHEN a request arrives THE phone SHALL show a notification within seconds, also while the application is
  closed. The notification SHALL carry no name, no reason and no computer: those are shown after the unlock.
- **AP-3.2** THE application SHALL show a list of open requests; each with its computer, program, reason, time and entries.
  Only the computer is proven: the page of a request SHALL show program and reason as what the computer says.
- **AP-3.3** THE owner SHALL be able to grant all entries of a request, some of them, or none.
- **AP-3.4** EVERY grant SHALL need a press and a fingerprint or the screen lock of its own. One exception: an unlock on the
  way to the requests (from the application's own notification, or when the vault has locked at the requests) SHALL count as
  the finger of the first answer after it, if all of this holds:
  - it is a real finger or screen lock, given in this launch, at most 60 seconds ago by a clock that nobody can set;
  - the answer gives entries or names, or connects a computer. Saving, disconnecting and removing a key always ask again;
  - the whole request has been on the screen, and no other window lies over the application;
  - there was no other answer, no lock, and the application has not left the screen since.

  The exception is kept in memory only. The button SHALL take a press only a second after it could be pressed for the first
  time, and never while another window covers it.
- **AP-3.5** IF an asked name does not match an entry exactly THEN THE application SHALL say so and let the owner choose
  the entry; it SHALL NOT guess.
- **AP-3.6** THE application SHALL keep a history of answered requests, without values.
- **AP-3.7** WHEN a request saves an entry THE application SHALL show what is new and what is replaced, the value hidden,
  and SHALL save it by the rules of VA-4.
- **AP-3.8** THE application SHALL work without the notification: opening it shows the same list.

## AP-4 The answer

- **AP-4.1** ONLY the computer that asked SHALL be able to open the answer, and only as the answer to that request.
- **AP-4.2** THE server SHALL drop an answer once the computer confirms that it has it, and after 10 minutes in any case.
- **AP-4.3** A request SHALL be answered at most once.

## AP-5 Computers connected the old way

- **AP-5.1** THE console SHALL no longer give a computer the vault key: `create`, `recover`, `pair` and `approve` keep
  working only with `--holds-vault-key`, for the day no phone is left.
- **AP-5.2** ON a computer that still holds the vault key THE console SHALL say so on every use and offer
  `secret vault give-up-key`, which connects it the new way first and only then removes the old key.

## AP-6 Signing in for a program

- **AP-6.1** A `sign-in` request SHALL name the services by their https addresses and SHALL carry the S256 challenge of a
  secret that only the asking program holds. The console SHALL need neither that secret nor see it.
- **AP-6.2** THE phone SHALL show the computer, the program, the reason and every service before anything can be pressed. A
  request with an address that is not https, that repeats or that carries more than a host and a path SHALL only be refusable.
- **AP-6.3** WHEN the owner presses "allow" THE phone SHALL open the sign-in page of the identity provider in the browser, for
  exactly these services and this challenge. The owner confirms there with the passkey; that is the finger of AP-3.4. The
  application SHALL NOT use its own sign-in, or any other, in place of it.
- **AP-6.4** WHEN the provider answers THE phone SHALL seal the one-time code into the answer. The code SHALL be useless without
  the program's secret, and SHALL never be shown, logged or kept in the history.
- **AP-6.5** IF the owner closes the page, the provider refuses or nothing comes back within 5 minutes THEN nothing SHALL be sent,
  and the request SHALL stay open.
- **AP-6.6** THE console SHALL hand the code over by the rule of AP-2.5.
- **AP-6.7** AN application that does not know the action SHALL say that it needs an update, SHALL NOT call the request damaged or
  old, and SHALL offer only to refuse it. The request SHALL stay open, so that the updated application can answer it.
- **AP-6.8** WHERE the request asks for a permission besides services THE phone SHALL show it as a line of its own, in words for
  the owner and marked as more than access to a service. A permission this version does not know SHALL make the request
  only refusable.
- **AP-6.9** THE request SHALL carry the lifetime it asks for, 1 to 168 whole hours. THE phone SHALL show it, let the owner choose
  another one before "allow", and show both when they differ. The provider ends the access.
- **AP-6.11** THE owner SHALL be able to leave out single services and permissions; at least one stays.
- **AP-6.10** WHEN the computer asks the provider for the first time THE phone SHALL say that the computer may send such requests from
  then on, and SHALL give the provider the name under which the owner connected the computer, not one from the request.

## AP-7 One link for a member's new device

A program may ask the identity provider for one link that lets one member in on a new device. The link is made by the owner's
passkey on the provider's own page and is shown there only; the vault carries nothing but the owner's attention.

- **AP-7.1** A `member-link` request SHALL carry the id of the request at the provider and nothing about the member or the
  application: the phone SHALL NOT repeat what a computer says about them.
- **AP-7.2** THE phone SHALL ask the provider, by that id, whose account it is, which application opens, which computer asked and
  how long the link lasts, and SHALL show them with the words that whoever opens the link signs in as that person. "Allow" SHALL
  be possible only once they are on the screen. IF the provider does not know the request THEN it SHALL only be refusable.
- **AP-7.3** WHEN the owner presses "allow" THE phone SHALL open the provider's page for this request in the browser. The passkey
  there is the finger of AP-3.4. The link SHALL never reach the application, the vault or the computer.
- **AP-7.4** WHEN the owner is back THE phone SHALL ask the provider again. Only when a link was made THE phone SHALL answer that it
  was; otherwise nothing SHALL be sent and the request SHALL stay open.
- **AP-7.6** WHEN a link for the request is there already (the application may have locked while the owner was sending it) THE phone
  SHALL offer first to close the request, which answers that the link was made and opens nothing, and apart from that to make
  another one, with the words that it cancels the one before.
- **AP-7.5** THE console SHALL end with "granted" for that answer and print nothing about the link.

## AP-9 This computer in the owner's remote terminal

The terminal's page adds the computer with the owner's passkey; the phone carries the request there and the answer back.

- **AP-9.1** A `terminal` request SHALL carry the computer's id at the terminal, its key and the hash of its login there, and a hash of
  the owner's device if the computer trusts one already. Its name is not in it: THE phone SHALL use the one the owner gave the computer here.
- **AP-9.2** THE request and its answer SHALL be sealed with a key made from the link key for this kind alone. The phone may use that
  key while the vault is locked, so it SHALL open and answer nothing else. The server learns the kind and nothing more, and tells the
  phone with the word `terminal`.
- **AP-9.3** A computer SHALL have one open request of this kind; a new one ends the one before.
- **AP-9.4** THE answer SHALL name the owner's account, device and key, and THE console SHALL print them as one line of JSON.
- **AP-9.5** One press on the notification SHALL open the terminal's page, with a request signed by the application that holds a one-time
  value S. No finger is asked for by the application, once the vault has been open in this version.
- **AP-9.6** THE phone SHALL take the answer only on its own listener on `127.0.0.1`, once, within 5 minutes, and only with a MAC under S
  over the signed request and every field of the answer. S goes to no server.
- **AP-9.7** THE phone SHALL refuse this kind for a computer that was not confirmed on this phone, for a request older than 24 hours, and
  for one it has answered.
- **AP-9.8** WHILE another computer holds the vault key THE phone SHALL not carry the request on, and SHALL name that computer with a way to
  disconnect it. Except for a computer that says it trusts an owner already: the terminal's page checks that hash.
- **AP-9.9** AFTER a refusal THE phone SHALL stay silent about this kind from that computer for an hour.
- **AP-9.10** WHEN the request comes before the vault was opened in this version THE phone SHALL open the vault first, without an error.
- **AP-9.12** WHILE more than one device holds the vault key THE console SHALL not take the answer to this request, and SHALL name them:
  any of them could have written it. Except for a computer that says it trusts an owner already. THE phone SHALL not carry the request on
  when the server shows no vault.
- **AP-9.11** THE phone SHALL keep the key of this kind in its key store: not exportable, usable only while the phone is unlocked, deleted
  when the computer is disconnected.

## AP-8 Words that stay on their line

- **AP-8.1** THE phone SHALL show a run of any spaces in a computer's words as one space, so that they cannot push words onto a line
  of their own.
- **AP-8.2** THE console SHALL refuse a reason or a program name with line breaks, marks of direction or letters that draw nothing,
  and say so, instead of sending what the phone would show in another way.
