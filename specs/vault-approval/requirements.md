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
  or changed entry.
- **AP-2.3** THE server SHALL see neither names, reasons nor values, only ids, sizes and times.
- **AP-2.4** A request SHALL end after 24 hours without an answer; the console SHALL be able to stop waiting and to
  collect the answer later by the id of the request.
- **AP-2.5** THE console SHALL keep the rule of V-4.3: a value goes to `--out <file>` or `--stdout`, never to the screen
  unasked.

## AP-3 Answering on the phone

- **AP-3.1** WHEN a request arrives THE phone SHALL show a notification within seconds, also while the application is
  closed. The notification SHALL carry no name, no reason and no computer: those are shown after the unlock.
- **AP-3.2** THE application SHALL show a list of open requests; each with its computer, program, reason, time and entries.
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
