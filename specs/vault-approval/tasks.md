# Vault approval — tasks

Every task starts with a failing test.

- [x] 1. Link key, sealed messages, vectors — AP-1.3, AP-4.1 — `vault/crypto/approval-sealing.test.ts`,
  `vault/approval/approval-messages.test.ts`, `scripts/android/check-seals.ts`
- [x] 2. Tables, store, routes, limits, sweep — AP-2.3, AP-2.4, AP-4 — `create-approval-store.test.ts`, `approval-api.test.ts`
- [x] 3. Web Push — AP-3.1 — `vault/push/push.test.ts`
- [x] 4. Console — AP-1, AP-2, AP-5 — `vault-approval.integration.test.ts`, `wait-for-owner.test.ts`
- [x] 5. End to end with a scripted phone — `vault-approval.integration.test.ts`
- [x] 5a. After the security review: connecting by a one-time secret, limits for each computer, replaced manifests, at most one
  notification in 30 seconds — replaced by 5b for the connecting; the tests above
- [x] 5b. The code on both screens in place of the link — AP-1.1, AP-1.2 — `vault/crypto/connect-code.test.ts` and the tests above
- [ ] 6. The phone application — AP-1.2, AP-1.4, AP-3 — its own branch
- [x] 8. `sign-in`: message, console, scripted phone, vectors — AP-6.1, AP-6.4, AP-6.6 — `approval-messages.test.ts`,
  `vault-approval.integration.test.ts`, `scripts/android/check-seals.ts`
- [x] 9. `sign-in` on the phone — AP-6.2 to AP-6.5, AP-6.7 — `ApproverTest`, `ApprovalVectorsTest`, `AgentSignInTest`, screenshots
- [x] 10. `member-link`: message, console, scripted phone, vectors — AP-7.1, AP-7.5 — `approval-messages.test.ts`,
  `vault-approval.integration.test.ts`
- [x] 11. `member-link` on the phone — AP-7.2 to AP-7.4 — `MemberLinkTest`, `ApproverTest`, `ApprovalVectorsTest`, screenshots
- [x] 14. A kind this version does not know — AP-6.7 — `InboxReaderTest`, `ApproverTest`, screenshot
- [x] 13. A link that is there already — AP-7.6 — `ApproverTest`, seen on the emulator against the real provider
- [x] 12. One line — AP-8; a name of an entry with several spaces in a row can now only be refused when saving — `ShownTest`, `vault-approval.integration.test.ts`
- [x] 15. `terminal`: message, its own key, the kind at the server, console, scripted phone, vectors — AP-9.1 to AP-9.4 —
  `terminal-key.test.ts`, `approval-messages.test.ts`, `approval-api.test.ts`, `create-approval-store.test.ts`,
  `parse-vault-args.test.ts`, `vault-approval.integration.test.ts`
- [x] 16. `terminal` on the phone — AP-9.5 to AP-9.11 — `TerminalVisitTest`, `TerminalLookTest`, `TerminalConnectorTest`,
  `InboxReaderTest`, `ApproverTest`, `CallbackListenerTest`, screenshots
- [x] 17. A forged answer of a device with the vault key — AP-9.12 — `vault-approval.integration.test.ts`, `TerminalConnectorTest`
- [ ] 18. Requests refused by the owner are kept in the phone's `terminals.answered` like the granted ones — AP-9.7
- [ ] 19. The phone deletes the key of this kind at the moment of disconnecting — AP-9.11
- [ ] 20. The console remembers the holders of the vault key when it sends this request; more than one then or when the answer is collected:
  the answer is dropped, and the request is sent again after the disconnecting — AP-9.12
- [ ] 7. Release, then `give-up-key` on every computer — AP-5
