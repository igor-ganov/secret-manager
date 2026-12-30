CREATE TABLE IF NOT EXISTS secrets (
  user_id INTEGER NOT NULL,
  key TEXT NOT NULL,
  value TEXT NOT NULL,
  PRIMARY KEY (user_id, key)
);

CREATE TABLE IF NOT EXISTS one_time_links (
  token TEXT PRIMARY KEY,
  value TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS pending_sets (
  user_id INTEGER PRIMARY KEY,
  key TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS user_settings (
  user_id INTEGER PRIMARY KEY,
  link_ttl_minutes INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS api_tokens (
  token_hash TEXT PRIMARY KEY,
  user_id INTEGER NOT NULL,
  label TEXT NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS api_tokens_user ON api_tokens (user_id);

CREATE TABLE IF NOT EXISTS accounts (
  account_id INTEGER PRIMARY KEY,
  name TEXT NOT NULL,
  user_handle TEXT NOT NULL UNIQUE,
  recovery_hash TEXT,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS passkeys (
  credential_id TEXT PRIMARY KEY,
  account_id INTEGER NOT NULL,
  public_key TEXT NOT NULL,
  counter INTEGER NOT NULL,
  transports TEXT NOT NULL,
  backed_up INTEGER NOT NULL,
  label TEXT NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS passkeys_account ON passkeys (account_id);

CREATE TABLE IF NOT EXISTS challenges (
  challenge TEXT PRIMARY KEY,
  flow TEXT NOT NULL,
  account_id INTEGER,
  payload TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS enrollments (
  code_hash TEXT PRIMARY KEY,
  account_id INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);

-- Replaced by device_requests (SQLite cannot add columns idempotently;
-- requests live ten minutes, so nothing is lost).
DROP TABLE IF EXISTS login_requests;

CREATE TABLE IF NOT EXISTS device_requests (
  code_hash TEXT PRIMARY KEY,
  poll_hash TEXT NOT NULL UNIQUE,
  kind TEXT NOT NULL,
  label TEXT NOT NULL,
  subject TEXT NOT NULL,
  callback TEXT NOT NULL,
  status TEXT NOT NULL,
  account_id INTEGER NOT NULL,
  issued_token TEXT NOT NULL,
  grant_code TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS telegram_links (
  telegram_user_id INTEGER PRIMARY KEY,
  account_id INTEGER NOT NULL,
  linked_at INTEGER NOT NULL
);

-- Secret files (specs/secret-files): bytes live in R2, these rows say where.
CREATE TABLE IF NOT EXISTS file_uploads (
  upload_id TEXT PRIMARY KEY,
  multipart_id TEXT NOT NULL,
  object_key TEXT NOT NULL,
  file_name TEXT NOT NULL,
  size_bytes INTEGER NOT NULL,
  content_type TEXT NOT NULL,
  ttl_minutes INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS file_uploads_expiry ON file_uploads (expires_at);

CREATE TABLE IF NOT EXISTS file_upload_parts (
  upload_id TEXT NOT NULL,
  part_number INTEGER NOT NULL,
  etag TEXT NOT NULL,
  PRIMARY KEY (upload_id, part_number)
);

CREATE TABLE IF NOT EXISTS one_time_files (
  token TEXT PRIMARY KEY,
  object_key TEXT NOT NULL,
  file_name TEXT NOT NULL,
  size_bytes INTEGER NOT NULL,
  content_type TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS one_time_files_expiry ON one_time_files (expires_at);

-- Vault (specs/vault): sealed on the client; the server holds no readable part.
CREATE TABLE IF NOT EXISTS vaults (
  vault_id TEXT PRIMARY KEY,
  subject TEXT NOT NULL UNIQUE,
  revision INTEGER NOT NULL,
  manifest TEXT NOT NULL
);

-- The vault key, wrapped once per device and for the paper key. removed_at: 0
-- while the copy is in use; the sweep deletes a removed one 90 days later.
-- (An unused table vault_keys of the first draft may still exist.)
CREATE TABLE IF NOT EXISTS vault_key_copies (
  vault_id TEXT NOT NULL,
  key_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  label TEXT NOT NULL,
  wrapped TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  removed_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (vault_id, key_id)
);

-- superseded_at: 0 while the version is current, else when it was replaced or
-- the entry was deleted; the sweep removes it 90 days later.
CREATE TABLE IF NOT EXISTS vault_entries (
  vault_id TEXT NOT NULL,
  entry_id TEXT NOT NULL,
  version INTEGER NOT NULL,
  body TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  superseded_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (vault_id, entry_id, version)
);

CREATE INDEX IF NOT EXISTS vault_entries_superseded ON vault_entries (superseded_at);

-- Replaced manifests: the list of entries as it was before a write. The sweep
-- removes one 90 days after it was replaced, like the entry versions.
CREATE TABLE IF NOT EXISTS vault_manifests (
  vault_id TEXT NOT NULL,
  revision INTEGER NOT NULL,
  manifest TEXT NOT NULL,
  superseded_at INTEGER NOT NULL,
  PRIMARY KEY (vault_id, revision)
);

CREATE INDEX IF NOT EXISTS vault_manifests_superseded ON vault_manifests (superseded_at);

-- Vault approval (specs/vault-approval): computers without the vault key and
-- what they ask. Sealed like the rest; a time that has not come yet is 0.
-- (An unused table vault_clients of version 0.2.0 may still exist.)
CREATE TABLE IF NOT EXISTS vault_computers (
  vault_id TEXT NOT NULL,
  client_id TEXT NOT NULL,
  label TEXT NOT NULL,
  name_key TEXT NOT NULL,
  public_key TEXT NOT NULL,
  commitment TEXT NOT NULL,
  phone_key TEXT NOT NULL DEFAULT '',
  phone_nonce TEXT NOT NULL DEFAULT '',
  nonce TEXT NOT NULL DEFAULT '',
  wrapped_link TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  seen_at INTEGER NOT NULL,
  connected_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (vault_id, client_id)
);

CREATE TABLE IF NOT EXISTS vault_asks (
  vault_id TEXT NOT NULL,
  request_id TEXT NOT NULL,
  client_id TEXT NOT NULL,
  ask TEXT NOT NULL,
  answer TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  answered_at INTEGER NOT NULL DEFAULT 0,
  closed_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (vault_id, request_id)
);

CREATE INDEX IF NOT EXISTS vault_asks_created ON vault_asks (created_at);

-- The asks the phone reads before the vault opens (AP-9.2); the others have no row.
CREATE TABLE IF NOT EXISTS vault_ask_kinds (
  vault_id TEXT NOT NULL,
  request_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  PRIMARY KEY (vault_id, request_id)
);

-- Web Push subscriptions, one per phone.
CREATE TABLE IF NOT EXISTS vault_push (
  vault_id TEXT NOT NULL,
  push_id TEXT NOT NULL,
  endpoint TEXT NOT NULL,
  p256dh TEXT NOT NULL,
  auth TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (vault_id, push_id)
);

-- When the phones of a vault were told, for the last hour, and the vaults where
-- something came that they could not be told about yet.
CREATE TABLE IF NOT EXISTS vault_push_sent (
  vault_id TEXT NOT NULL,
  told_at INTEGER NOT NULL,
  PRIMARY KEY (vault_id, told_at)
);

CREATE TABLE IF NOT EXISTS vault_push_held (
  vault_id TEXT PRIMARY KEY
);
