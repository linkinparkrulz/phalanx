//! What the vault needs from the phone's key storage.

/// Opens the vault's database, and says how old that database may be.
#[derive(Clone, PartialEq, Eq, uniffi::Record)]
pub struct Seal {
    /// 32 bytes.
    pub db_key: Vec<u8>,
    /// Goes up by one each time signing nonces are used.
    pub generation: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error, uniffi::Error)]
pub enum KeeperError {
    /// The seal's key is gone: these files are an old copy, or came from another phone or install.
    #[error("the key for these files no longer exists")]
    KeyGone,
    #[error("key storage failed: {reason}")]
    Unavailable { reason: String },
}

impl From<uniffi::UnexpectedUniFFICallbackError> for KeeperError {
    fn from(e: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Unavailable { reason: e.reason }
    }
}

/// Keeps one vault's [`Seal`] on disk, encrypted by a key that can't leave the phone.
///
/// This is what stops an old copy of the app's files from signing. Restoring old files would bring
/// back used nonces, and signing twice with one nonce gives away the key share. So each `store`
/// must encrypt the seal with a **new** hardware key and destroy the one before it. A copy of the
/// files made earlier then has a seal that nothing can open.
#[uniffi::export(with_foreign)]
pub trait KeyKeeper: Send + Sync {
    /// The current seal, or `None` if none was ever stored here.
    fn load(&self) -> Result<Option<Seal>, KeeperError>;

    /// Replaces the seal. It must be on disk, and every earlier key destroyed, before this returns.
    fn store(&self, seal: Seal) -> Result<(), KeeperError>;
}
