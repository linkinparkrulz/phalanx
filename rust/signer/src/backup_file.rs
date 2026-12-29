//! The encryption of a backup file. The app decides what is in it and where it is kept.
//!
//! Everything is in the age format (age-encryption.org/v1), so other software can open it. The password
//! only locks a random key, and that key opens the contents. So the phone can write a new backup
//! later without asking for the password, or being able to read the last one.

use age::{scrypt, secrecy::ExposeSecret, secrecy::SecretString, x25519, DecryptError};
use zeroize::Zeroizing;

/// 128 MB of memory, and about a second on a phone. Each step more doubles both.
const WORK: u8 = 17;
/// More could stop a phone, and no file of ours asks for it.
const MAX_WORK: u8 = 18;

#[derive(Clone, Copy, Debug, PartialEq, Eq, thiserror::Error, uniffi::Error)]
pub enum BackupError {
    #[error("the password is wrong, or the file is damaged")]
    WrongPassword,
    #[error("the backup is damaged")]
    Damaged,
    #[error("choose a password")]
    NoPassword,
}

/// What a phone keeps to write more backups with the same password. It can't open any.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct BackupLock {
    pub public_key: String,
    /// The key that opens the contents, encrypted by the password. It goes into every file.
    pub locked_key: String,
}

#[derive(Clone, PartialEq, Eq, uniffi::Record)]
pub struct OpenedBackup {
    pub contents: String,
    pub lock: BackupLock,
}

/// Slow on purpose, and checks that the password opens it again.
#[uniffi::export]
pub fn new_backup_lock(password: String) -> Result<BackupLock, BackupError> {
    if password.is_empty() {
        return Err(BackupError::NoPassword);
    }
    let key = x25519::Identity::generate();
    let mut recipient = scrypt::Recipient::new(SecretString::from(password.clone()));
    recipient.set_work_factor(WORK);
    let locked_key = age::encrypt_and_armor(&recipient, key.to_string().expose_secret().as_bytes());
    let lock = BackupLock {
        public_key: key.to_public().to_string(),
        locked_key: locked_key.map_err(|_| BackupError::Damaged)?,
    };
    match unlock(&lock.locked_key, password)?.to_public().to_string() == lock.public_key {
        true => Ok(lock),
        false => Err(BackupError::Damaged),
    }
}

/// Encrypts `contents`, for a file that also holds the lock's `locked_key`.
#[uniffi::export]
pub fn seal_backup(lock: BackupLock, contents: String) -> Result<String, BackupError> {
    let contents = Zeroizing::new(contents);
    let to: x25519::Recipient = lock.public_key.parse().map_err(|_| BackupError::Damaged)?;
    age::encrypt_and_armor(&to, contents.as_bytes()).map_err(|_| BackupError::Damaged)
}

#[uniffi::export]
pub fn open_backup(locked_key: String, sealed: String, password: String) -> Result<OpenedBackup, BackupError> {
    let key = unlock(&locked_key, password)?;
    let contents = age::decrypt(&key, sealed.as_bytes()).map_err(|_| BackupError::Damaged)?;
    let contents = String::from_utf8(contents).map_err(|_| BackupError::Damaged)?;
    Ok(OpenedBackup { contents, lock: BackupLock { public_key: key.to_public().to_string(), locked_key } })
}

fn unlock(locked_key: &str, password: String) -> Result<x25519::Identity, BackupError> {
    let mut identity = scrypt::Identity::new(SecretString::from(password));
    identity.set_max_work_factor(MAX_WORK);
    let key = age::decrypt(&identity, locked_key.as_bytes()).map_err(|e| match e {
        DecryptError::DecryptionFailed | DecryptError::KeyDecryptionFailed => BackupError::WrongPassword,
        _ => BackupError::Damaged,
    })?;
    let key = Zeroizing::new(key);
    std::str::from_utf8(&key).ok().and_then(|k| k.trim().parse().ok()).ok_or(BackupError::Damaged)
}
