# Vault for Android — tasks

Every task starts with a failing test.

## Version 0.1

- [x] 1. Vectors from the TypeScript; crypto — V-2 — `crypto/*Test.kt`
- [x] 2. Opening, checking, saving with retries, merge, search — VA-4 — `vault/*Test.kt`
- [x] 3. Sign-in and refresh — VA-1 — `signin/*Test.kt`
- [x] 4. Pairing code, connecting — VA-2 — `pairing/*Test.kt`
- [x] 5. Keystore, files, lock, clipboard — VA-3, VA-5 — on an emulator
- [x] 6. Screens in two languages and themes — VA-4, VA-6 — on an emulator, screenshots
- [x] 7. Build and release workflow
- [ ] 8. First run on the owner's phone against the real vault

## Version 0.1.1

- [x] 16. Connecting by the sign-in alone — VA-2.0 — `pairing/RequestAccessTest.kt`, on an emulator

## Version 0.2

- [x] 17. Link key, asks, answers, the proof of a computer — AP-1, AP-4 — `approval/*Test.kt`, vectors both ways
- [x] 18. Requests, choice per entry, saving, history — AP-3, VA-7 — `approval/ApproverTest.kt`, on an emulator
- [x] 19. Disconnecting computers and devices — VA-2.6, AP-1.4 — on an emulator
- [x] 20. Notifications through UnifiedPush — AP-3.1 — on an emulator with Play services
- [x] 21. Newer version — VA-8 — `update/NewerReleaseTest.kt`

## Version 0.2.1

- [x] 22. Requests in the look of the vault — VA-7.6, VA-7.7 — `approval/TellingTest.kt`, on an emulator
- [x] 23. From the notification to the request, one finger — VA-7.1, AP-3.4 — `app/UnlockPassTest.kt`, `app/InboxTest.kt`
- [x] 24. Connecting by a code on both screens — VA-7.2 — `approval/MeetingTest.kt`, vectors both ways
- [x] 25. Screenshots allowed, a switch against them — VA-3.3 — on an emulator

## Later

- [ ] 9. Autofill service — V-7.3
- [ ] 10. Passkeys through Credential Manager — V-8.1
- [ ] 11. Company vault next to the personal one — V-9
- [ ] 12. New vault key after a device is removed — vault design §2 (no client does it yet)
- [ ] 13. History of an entry — V-3.3
- [ ] 14. Adding a file as a value — V-3.4
- [ ] 15. Tests on an emulator in CI
