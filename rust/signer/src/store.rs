//! The vault's encrypted database (SQLCipher).

use crate::VaultError;
use rusqlite::{params, Connection, OptionalExtension};
use std::path::Path;
use zeroize::Zeroizing;

const FORMAT: i64 = 2;

const TABLES: &str = "
    CREATE TABLE meta (name TEXT PRIMARY KEY, value BLOB NOT NULL) WITHOUT ROWID;
    CREATE TABLE slots (id INTEGER PRIMARY KEY, value BLOB NOT NULL);
    CREATE TABLE signer_log (id INTEGER PRIMARY KEY, value BLOB NOT NULL);
    CREATE TABLE coordinator_log (id INTEGER PRIMARY KEY, value BLOB NOT NULL);
    CREATE TABLE peers (contact TEXT PRIMARY KEY, sent INTEGER NOT NULL, seen INTEGER NOT NULL);
    CREATE TABLE outbox (contact TEXT, seq INTEGER, body BLOB NOT NULL, PRIMARY KEY (contact, seq));
    CREATE TABLE joined (contact TEXT PRIMARY KEY);
    CREATE TABLE streams (id BLOB PRIMARY KEY, contact TEXT NOT NULL);
    CREATE TABLE old_phones (device TEXT PRIMARY KEY, contact TEXT NOT NULL);
    CREATE TABLE requests (id BLOB PRIMARY KEY, contact TEXT NOT NULL, body BLOB NOT NULL, answer INTEGER NOT NULL);
    CREATE TABLE refusals (id BLOB, contact TEXT, PRIMARY KEY (id, contact));
";

pub(crate) struct Store(Connection);

type Res<T> = Result<T, VaultError>;

impl From<rusqlite::Error> for VaultError {
    fn from(e: rusqlite::Error) -> Self {
        // SQLite's messages name tables and causes, never stored values.
        VaultError::Storage { reason: e.to_string() }
    }
}

/// Its id, who asked, the request itself, and the answer given.
type SavedRequest = (Vec<u8>, String, Vec<u8>, i64);

/// The two append-only histories that rebuild Frostsnap's signer and coordinator.
#[derive(Clone, Copy)]
pub(crate) enum Log {
    Signer,
    Coordinator,
}

impl Log {
    fn table(self) -> &'static str {
        match self {
            Log::Signer => "signer_log",
            Log::Coordinator => "coordinator_log",
        }
    }
}

impl Store {
    /// Opens the file and takes a lock on it that lasts until the store is dropped.
    pub fn open(path: &Path, key: &[u8]) -> Res<Self> {
        let db = Connection::open(path)?;
        let hex = Zeroizing::new(key.iter().map(|b| format!("{b:02x}")).collect::<String>());
        // A raw 32-byte key, so SQLCipher doesn't stretch it like a password.
        let key = Zeroizing::new(format!("PRAGMA key = \"x'{}'\";", *hex));
        db.execute_batch(&key)?;
        if db.query_row("PRAGMA cipher_version", [], |r| r.get::<_, String>(0)).optional()?.is_none() {
            return Err(VaultError::Storage { reason: "this build has no database encryption".into() });
        }
        db.execute_batch(
            "PRAGMA locking_mode = EXCLUSIVE; PRAGMA journal_mode = DELETE; PRAGMA synchronous = EXTRA;
             PRAGMA secure_delete = ON; PRAGMA temp_store = MEMORY; BEGIN EXCLUSIVE; COMMIT;",
        )
        .map_err(|e| match e.sqlite_error_code() {
            Some(rusqlite::ErrorCode::DatabaseBusy) => VaultError::InUse,
            Some(rusqlite::ErrorCode::NotADatabase) => VaultError::OldCopy,
            _ => e.into(),
        })?;
        Ok(Self(db))
    }

    /// False for a file whose creation was cut short.
    pub fn is_set_up(&self) -> Res<bool> {
        Ok(self.0.query_row("SELECT count(*) FROM sqlite_master", [], |r| r.get::<_, i64>(0))? > 0)
    }

    pub fn create_tables(&self) -> Res<()> {
        self.0.execute_batch(TABLES)?;
        self.set("format", &FORMAT.to_be_bytes())
    }

    pub fn check_format(&self) -> Res<()> {
        match self.get("format")? {
            Some(v) if v == FORMAT.to_be_bytes() => Ok(()),
            _ => Err(VaultError::Storage { reason: "this wallet was saved by a different app version".into() }),
        }
    }

    pub fn begin(&self) -> Res<()> {
        Ok(self.0.execute_batch("BEGIN IMMEDIATE")?)
    }
    pub fn commit(&self) -> Res<()> {
        Ok(self.0.execute_batch("COMMIT")?)
    }
    pub fn rollback(&self) -> Res<()> {
        Ok(self.0.execute_batch("ROLLBACK")?)
    }

    pub fn get(&self, name: &str) -> Res<Option<Vec<u8>>> {
        Ok(self.0.query_row("SELECT value FROM meta WHERE name = ?", [name], |r| r.get(0)).optional()?)
    }
    pub fn secret<const N: usize>(&self, name: &str) -> Res<[u8; N]> {
        let value = Zeroizing::new(self.get(name)?.unwrap_or_default());
        value.as_slice().try_into().map_err(|_| VaultError::Storage { reason: format!("{name} is missing") })
    }
    pub fn has(&self, name: &str) -> Res<bool> {
        Ok(self.get(name)?.is_some())
    }
    pub fn set(&self, name: &str, value: &[u8]) -> Res<()> {
        self.0.execute("INSERT OR REPLACE INTO meta VALUES (?, ?)", params![name, value])?;
        Ok(())
    }
    pub fn clear(&self, name: &str) -> Res<()> {
        self.0.execute("DELETE FROM meta WHERE name = ?", [name])?;
        Ok(())
    }

    pub fn slot(&self, id: usize) -> Res<Vec<u8>> {
        let value = self.0.query_row("SELECT value FROM slots WHERE id = ?", [id], |r| r.get(0)).optional()?;
        Ok(value.unwrap_or_default())
    }
    pub fn set_slot(&self, id: usize, value: &[u8]) -> Res<()> {
        self.0.execute("INSERT OR REPLACE INTO slots VALUES (?, ?)", params![id, value])?;
        Ok(())
    }

    pub fn log(&self, log: Log) -> Res<Vec<Vec<u8>>> {
        self.column(&format!("SELECT value FROM {} ORDER BY id", log.table()))
    }
    pub fn append(&self, log: Log, value: &[u8]) -> Res<()> {
        self.0.execute(&format!("INSERT INTO {} (value) VALUES (?)", log.table()), [value])?;
        Ok(())
    }

    // ---- ordered delivery

    pub fn add_peer(&self, contact: &str) -> Res<()> {
        self.0.execute("INSERT INTO peers VALUES (?, 0, 0)", [contact])?;
        Ok(())
    }
    pub fn seen(&self, contact: &str) -> Res<u64> {
        Ok(self.0.query_row("SELECT seen FROM peers WHERE contact = ?", [contact], |r| r.get(0))?)
    }
    pub fn set_seen(&self, contact: &str, seq: u64) -> Res<()> {
        self.0.execute("UPDATE peers SET seen = ? WHERE contact = ?", params![seq, contact])?;
        Ok(())
    }
    pub fn queue(&self, contact: &str, body: &[u8]) -> Res<()> {
        self.0.execute("UPDATE peers SET sent = sent + 1 WHERE contact = ?", [contact])?;
        self.0.execute(
            "INSERT INTO outbox SELECT contact, sent, ? FROM peers WHERE contact = ?",
            params![body, contact],
        )?;
        Ok(())
    }
    pub fn unacknowledged(&self, contact: &str) -> Res<Vec<(u64, Vec<u8>)>> {
        let mut q = self.0.prepare_cached("SELECT seq, body FROM outbox WHERE contact = ? ORDER BY seq")?;
        let rows = q.query_map([contact], |r| Ok((r.get(0)?, r.get(1)?)))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }
    pub fn acknowledged(&self, contact: &str, up_to: u64) -> Res<()> {
        let up_to = i64::try_from(up_to).unwrap_or(i64::MAX);
        self.0.execute("DELETE FROM outbox WHERE contact = ? AND seq <= ?", params![contact, up_to])?;
        Ok(())
    }

    /// Forgets everything said and heard, to begin again with a new phone.
    pub fn restart_peer(&self, contact: &str) -> Res<()> {
        self.0.execute("DELETE FROM outbox WHERE contact = ?", [contact])?;
        self.0.execute("UPDATE peers SET sent = 0, seen = 0 WHERE contact = ?", [contact])?;
        Ok(())
    }
    pub fn add_old_phone(&self, device: &str, contact: &str) -> Res<()> {
        self.0.execute("INSERT INTO old_phones VALUES (?, ?)", [device, contact])?;
        Ok(())
    }
    /// Device and contact.
    pub fn old_phones(&self) -> Res<Vec<(String, String)>> {
        let mut q = self.0.prepare_cached("SELECT device, contact FROM old_phones")?;
        let rows = q.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    // ---- setup

    pub fn add_joined(&self, contact: &str) -> Res<()> {
        self.0.execute("INSERT OR IGNORE INTO joined VALUES (?)", [contact])?;
        Ok(())
    }
    pub fn joined(&self) -> Res<Vec<String>> {
        self.column("SELECT contact FROM joined")
    }

    // ---- signing

    pub fn stream_owner(&self, id: &[u8]) -> Res<Option<String>> {
        Ok(self.0.query_row("SELECT contact FROM streams WHERE id = ?", [id], |r| r.get(0)).optional()?)
    }
    pub fn stream_count(&self, contact: &str) -> Res<usize> {
        Ok(self.0.query_row("SELECT count(*) FROM streams WHERE contact = ?", [contact], |r| r.get(0))?)
    }
    pub fn add_stream(&self, id: &[u8], contact: &str) -> Res<()> {
        self.0.execute("INSERT INTO streams VALUES (?, ?)", params![id, contact])?;
        Ok(())
    }

    /// Removes this member's streams and returns their ids.
    pub fn take_streams(&self, contact: &str) -> Res<Vec<Vec<u8>>> {
        let mut q = self.0.prepare_cached("DELETE FROM streams WHERE contact = ? RETURNING id")?;
        let rows = q.query_map([contact], |r| r.get(0))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    pub fn add_request(&self, id: &[u8], contact: &str, body: &[u8]) -> Res<()> {
        self.0.execute("INSERT OR IGNORE INTO requests VALUES (?, ?, ?, 0)", params![id, contact, body])?;
        Ok(())
    }
    /// Oldest first.
    pub fn requests(&self) -> Res<Vec<SavedRequest>> {
        let mut q = self.0.prepare_cached("SELECT id, contact, body, answer FROM requests ORDER BY rowid")?;
        let rows = q.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }
    pub fn answer_request(&self, id: &[u8], answer: i64) -> Res<()> {
        self.0.execute("UPDATE requests SET answer = ? WHERE id = ?", params![answer, id])?;
        Ok(())
    }
    pub fn forget_request(&self, id: &[u8]) -> Res<()> {
        self.0.execute("DELETE FROM requests WHERE id = ?", [id])?;
        self.0.execute("DELETE FROM refusals WHERE id = ?", [id])?;
        Ok(())
    }

    pub fn add_refusal(&self, id: &[u8], contact: &str) -> Res<()> {
        self.0.execute("INSERT OR IGNORE INTO refusals VALUES (?, ?)", params![id, contact])?;
        Ok(())
    }
    pub fn refusals(&self, id: &[u8]) -> Res<Vec<String>> {
        let mut q = self.0.prepare_cached("SELECT contact FROM refusals WHERE id = ?")?;
        let rows = q.query_map([id], |r| r.get(0))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }

    fn column<T: rusqlite::types::FromSql>(&self, sql: &str) -> Res<Vec<T>> {
        let mut q = self.0.prepare_cached(sql)?;
        let rows = q.query_map([], |r| r.get(0))?;
        Ok(rows.collect::<Result<_, _>>()?)
    }
}

#[cfg(test)]
impl Store {
    pub fn replace_unsent(&self, contact: &str, seq: u64, body: &[u8]) -> Res<()> {
        self.0.execute("UPDATE outbox SET body = ? WHERE contact = ? AND seq = ?", params![body, contact, seq])?;
        Ok(())
    }
    pub fn a_stream_of(&self, contact: &str) -> Vec<u8> {
        self.0.query_row("SELECT id FROM streams WHERE contact = ?", [contact], |r| r.get(0)).unwrap()
    }
}
