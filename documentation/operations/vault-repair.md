# Repairing the vault after a hostile write

Somebody with a sign-in of the owner cannot read the vault, but can overwrite its list of entries and the entries with
bytes that do not open. The devices then say that the vault cannot be opened. What was replaced stays in the database for
90 days, so the state before the write can be put back.

1. End the attacker's access first: end all sessions of the owner in the SSO, and sign in again.
2. Make a copy of the database.
3. Find the last good state. Each row is a replaced list, `superseded_at` is the time of the write that replaced it:

   ```sql
   SELECT revision, superseded_at, LENGTH(manifest) FROM vault_manifests WHERE vault_id = '<vault>' ORDER BY revision DESC;
   ```

   Take the highest revision whose replacing write was not made by the owner. It must not be lower than what the devices
   have opened, or they refuse it as an older state.
4. Put it back, with the revision and the `superseded_at` of that row, all statements in one batch:

   ```sql repair
   DELETE FROM vault_entries WHERE vault_id = '<vault>' AND created_at >= <time>;
   UPDATE vault_entries SET superseded_at = 0 WHERE vault_id = '<vault>' AND superseded_at >= <time>;
   UPDATE vault_key_copies SET removed_at = 0 WHERE vault_id = '<vault>' AND removed_at >= <time>;
   UPDATE vaults SET revision = <revision>, manifest = (SELECT manifest FROM vault_manifests WHERE vault_id = '<vault>' AND revision = <revision>) WHERE vault_id = '<vault>';
   ```

   The first statement removes the hostile versions of entries: left in place, they would both hide the good ones and keep
   the devices from saving the next version. The third one also brings back a device that the owner removed since then;
   leave it out, or remove that device again.
5. Open the vault on the phone and save something. If the phone says that the entries do not match the list, the time or the
   revision was wrong: go back to the copy.

The next write replaces the kept row of the same revision, so rows of the hostile writes need not be deleted.
