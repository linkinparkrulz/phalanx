//! The interface the app uses.

use crate::engine::Engine;
use crate::keeper::{KeeperError, KeyKeeper};
use crate::wire::Plan;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error, uniffi::Error)]
pub enum VaultError {
    #[error("there is no wallet here")]
    NotFound,
    #[error("there is already a wallet here")]
    AlreadyExists,
    /// The app stopped while creating it. It holds nothing, so delete the folder and create again.
    #[error("creating this wallet was cut short")]
    Unfinished,
    #[error("this wallet is already open")]
    InUse,
    /// These files were restored or copied. Signing from them could give away the key share, so
    /// they stay closed for good. Recover from the written words instead.
    #[error("these files are an old copy and can't be used")]
    OldCopy,
    /// An earlier action failed half way. Open the vault again to continue from what was saved.
    #[error("the wallet was closed after a problem")]
    Closed,
    #[error("the wallet can't be saved or read: {reason}")]
    Storage { reason: String },
    #[error("this phone hasn't joined a plan yet")]
    NoPlan,
    #[error("the wallet isn't ready yet")]
    NotReady,
    #[error("there is no such proposal to answer")]
    NoSuchProposal,
    #[error("there isn't enough to pay this and the fee")]
    NotEnough,
    #[error("a word is wrong, or in the wrong place")]
    WrongWords,
    /// Something asked for on this phone isn't possible.
    #[error("{reason}")]
    Invalid { reason: String },
    /// Something another member sent isn't acceptable.
    #[error("{reason}")]
    Refused { reason: String },
}

impl VaultError {
    pub(crate) fn invalid(reason: impl Into<String>) -> Self {
        Self::Invalid { reason: reason.into() }
    }
    pub(crate) fn refused(reason: impl Into<String>) -> Self {
        Self::Refused { reason: reason.into() }
    }
}

impl From<KeeperError> for VaultError {
    fn from(e: KeeperError) -> Self {
        match e {
            KeeperError::KeyGone => Self::OldCopy,
            KeeperError::Unavailable { reason } => Self::Storage { reason },
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Status {
    /// This phone's public key for this wallet. The organiser needs it to write the plan.
    pub device: String,
    pub plan: Option<Plan>,
    pub stage: Stage,
    pub is_backup_checked: bool,
    /// How many times signing has replaced the storage key, plus one.
    pub generation: u64,
    /// The other members this phone can ask to sign. After a restore, those who accepted this phone.
    pub linked: Vec<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Stage {
    NoPlan,
    MakingKeys,
    /// People should compare the code on every phone before confirming it.
    CompareCode {
        code: String,
        everyone_matches: bool,
    },
    EnterWords,
    /// The shares exist. The phones are still telling each other what they need to sign later, so
    /// nobody should pay in yet.
    Linking,
    Ready,
    Failed {
        reason: String,
    },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Chain {
    Receive,
    Change,
}

/// Lets independent software watch the wallet. Not secret, but shows every address.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Descriptors {
    pub receive: String,
    pub change: String,
}

#[derive(Clone, PartialEq, Eq, uniffi::Record)]
pub struct BackupWords {
    pub share_number: u32,
    /// 25 words.
    pub words: Vec<String>,
}

/// What a member needs besides the words to come back alone on a new phone. It can't spend, but it
/// shows every address and who the members are.
#[derive(Clone, Debug, PartialEq, Eq, bincode::Encode, bincode::Decode, uniffi::Record)]
pub struct WalletRecord {
    pub plan: Plan,
    /// In the order of the plan's members.
    pub share_numbers: Vec<u32>,
    /// 33 bytes for each approval the wallet needs. Together with one share it identifies the wallet.
    pub public_polynomial: Vec<u8>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Coin {
    pub txid: String,
    pub vout: u32,
    pub sats: u64,
    pub chain: Chain,
    pub index: u32,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Payment {
    pub coins: Vec<Coin>,
    pub to: String,
    pub sats: u64,
    /// Sats per virtual byte.
    pub fee_rate: u64,
    /// The change address to use if anything is left over.
    pub change_index: u32,
    /// Contacts, as many as the threshold. May leave out this phone.
    pub signers: Vec<String>,
}

/// What a payment would cost.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Quote {
    pub fee_sats: u64,
    /// What comes back to the wallet. 0 if nothing does.
    pub change_sats: u64,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum OutputOwner {
    SomeoneElse,
    ThisWallet { index: u32 },
    Change { index: u32 },
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Output {
    /// Missing when the script has no address form. The app must say so.
    pub address: Option<String>,
    pub script: String,
    pub sats: u64,
    pub owner: OutputOwner,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Answer {
    /// This phone proposed it, but isn't one of the signers.
    NotAsked,
    NotYet,
    Approved,
    Refused,
    /// The proposer cancelled it first.
    Withdrawn,
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct Proposal {
    pub id: String,
    pub proposer: String,
    pub txid: String,
    pub coins: Vec<Coin>,
    pub outputs: Vec<Output>,
    pub fee_sats: u64,
    pub fee_rate: f64,
    pub signers: Vec<String>,
    /// Only the proposer's phone learns who approved.
    pub approved_by: Vec<String>,
    pub refused_by: Vec<String>,
    pub my_answer: Answer,
    /// Ready to broadcast. Only on the proposer's phone.
    pub signed_tx: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Event {
    /// Every phone reported the same setup. The owner can compare and confirm the code.
    CodeReady {
        code: String,
    },
    SetupFailed {
        reason: String,
    },
    Ready,
    ApprovalAsked {
        id: String,
        contact: String,
    },
    Approved {
        id: String,
        contact: String,
    },
    Refused {
        id: String,
        contact: String,
    },
    Withdrawn {
        id: String,
        contact: String,
    },
    Signed {
        id: String,
    },
    /// Another member sent something this phone won't act on.
    MessageRefused {
        contact: String,
        reason: String,
    },
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct OutgoingLetter {
    pub bytes: Vec<u8>,
    /// Send a fresh letter again later if no answer comes. False for a bare acknowledgement.
    pub needs_reply: bool,
}

/// One member's share of one wallet, and everything needed to use it.
///
/// Each action is saved completely or not at all, and signatures only become available from
/// [`Vault::letter_for`] or [`Vault::proposals`] once the used nonces can't come back.
#[derive(uniffi::Object)]
pub struct Vault(Mutex<Option<Engine>>);

const FILE: &str = "vault.db";

impl Vault {
    pub(crate) fn act<T>(&self, action: impl FnOnce(&mut Engine) -> Result<T, VaultError>) -> Result<T, VaultError> {
        self.guard(None, |engine| {
            engine.db.begin()?;
            let result = action(engine);
            // Frostsnap can change its state before it reports an error, so save either way.
            engine.save().map(|()| result)
        })?
    }

    /// Closes the vault if saving failed or the code panicked, because memory may then be ahead of
    /// what is saved. `item` is the message being handled, which must not be tried again.
    pub(crate) fn guard<T>(
        &self,
        item: Option<(&str, u64)>,
        action: impl FnOnce(&mut Engine) -> Result<T, VaultError>,
    ) -> Result<T, VaultError> {
        let mut slot = self.0.lock().map_err(|_| VaultError::Closed)?;
        let engine = slot.as_mut().ok_or(VaultError::Closed)?;
        match catch_unwind(AssertUnwindSafe(|| action(engine))) {
            Ok(Ok(value)) => Ok(value),
            Ok(Err(e)) => {
                *slot = None;
                Err(e)
            }
            Err(_) => {
                if let Some((contact, seq)) = item {
                    let db = &engine.db;
                    let _ = db.rollback();
                    let _ = db.begin().and_then(|()| db.set_seen(contact, seq)).and_then(|()| db.commit());
                }
                *slot = None;
                Err(VaultError::Closed)
            }
        }
    }

    fn path(folder: String) -> PathBuf {
        PathBuf::from(folder).join(FILE)
    }
}

#[uniffi::export]
impl Vault {
    /// Makes a new key for one wallet, in an existing empty folder.
    #[uniffi::constructor]
    pub fn create(folder: String, keeper: Arc<dyn KeyKeeper>) -> Result<Arc<Self>, VaultError> {
        Ok(Arc::new(Self(Mutex::new(Some(Engine::create(&Self::path(folder), keeper)?)))))
    }

    #[uniffi::constructor]
    pub fn open(folder: String, keeper: Arc<dyn KeyKeeper>) -> Result<Arc<Self>, VaultError> {
        Ok(Arc::new(Self(Mutex::new(Some(Engine::open(&Self::path(folder), keeper)?)))))
    }

    /// Forgets the secrets in memory and releases the files. Open the vault again to use it.
    pub fn lock(&self) {
        *self.0.lock().unwrap_or_else(|e| e.into_inner()) = None;
    }

    pub fn status(&self) -> Result<Status, VaultError> {
        self.act(|e| e.status())
    }

    /// Accepts the plan from an invitation. The organiser's phone then starts the setup.
    pub fn join(&self, plan: Plan) -> Result<(), VaultError> {
        self.act(|e| e.join(plan))
    }

    /// The owner compared the code with the other members, and it's the same everywhere.
    pub fn confirm_code(&self) -> Result<(), VaultError> {
        self.act(|e| e.confirm_code())
    }

    /// What to send this member now, if anything. Contains everything they haven't acknowledged.
    pub fn letter_for(&self, contact: String) -> Result<Option<OutgoingLetter>, VaultError> {
        self.act(|e| e.letter_for(&contact))
    }

    /// Takes a letter that the messaging service has proven to be from `contact`.
    pub fn receive(&self, contact: String, bytes: Vec<u8>) -> Result<(), VaultError> {
        let (from, items) = self.act(|e| e.open_letter(&contact, &bytes))?;
        for (seq, body) in items {
            self.guard(Some((&contact, seq)), |engine| {
                engine.db.begin()?;
                let result = engine.take_item(&contact, from, seq, &body);
                engine.save().and(result)
            })?;
        }
        Ok(())
    }

    /// What happened since the last call. Kept in memory only, so use [`Vault::status`] and
    /// [`Vault::proposals`] after a restart.
    pub fn take_events(&self) -> Result<Vec<Event>, VaultError> {
        self.act(|e| Ok(e.take_events()))
    }

    pub fn address(&self, chain: Chain, index: u32) -> Result<String, VaultError> {
        self.act(|e| e.address(chain, index))
    }

    pub fn descriptors(&self) -> Result<Descriptors, VaultError> {
        self.act(|e| e.descriptors())
    }

    /// What [`Vault::propose`] would make of this payment. Nothing is saved or sent.
    pub fn quote(&self, payment: Payment) -> Result<Quote, VaultError> {
        self.act(|e| e.quote(&payment))
    }

    /// Asks the chosen signers to approve a payment, and returns the proposal's id. This phone
    /// still has to approve it too if it's one of them.
    pub fn propose(&self, payment: Payment) -> Result<String, VaultError> {
        self.act(|e| e.propose(payment))
    }

    pub fn proposals(&self) -> Result<Vec<Proposal>, VaultError> {
        self.act(|e| e.proposals())
    }

    /// Signs. Call it only after the owner has reviewed this exact proposal.
    pub fn approve(&self, id: String) -> Result<(), VaultError> {
        self.act(|e| e.approve(&id))
    }

    pub fn refuse(&self, id: String) -> Result<(), VaultError> {
        self.act(|e| e.refuse(&id))
    }

    pub fn cancel(&self, id: String) -> Result<(), VaultError> {
        self.act(|e| e.cancel(&id))
    }

    pub fn forget(&self, id: String) -> Result<(), VaultError> {
        self.act(|e| e.forget(&id))
    }

    /// Secret: a threshold of members' words can spend everything.
    pub fn backup_words(&self) -> Result<BackupWords, VaultError> {
        self.act(|e| e.backup_words())
    }

    /// Checks what the owner wrote down against this phone's share.
    pub fn check_backup(&self, typed: BackupWords) -> Result<bool, VaultError> {
        self.act(|e| e.check_backup(typed))
    }

    /// Belongs in every backup, next to the words. It changes when a member's phone is replaced.
    pub fn wallet_record(&self) -> Result<WalletRecord, VaultError> {
        self.act(|e| e.wallet_record())
    }

    /// Brings this member's share back on a new phone, in a vault that hasn't joined anything. The
    /// others keep their phones. The wallet is ready once enough of them called
    /// [`Vault::replace_phone`].
    ///
    /// It doesn't stop the lost phone's share from working. If someone may get into that phone, the
    /// members should move their coins to a new wallet.
    pub fn restore(&self, record: WalletRecord, words: BackupWords) -> Result<(), VaultError> {
        self.act(|e| e.restore(record, words))
    }

    /// A code for a member's new phone. It's the same on the new phone and on any member's phone that
    /// was told the right device. People should compare it before accepting the phone.
    pub fn phone_code(&self, contact: String, device: String) -> Result<String, VaultError> {
        self.act(|e| e.phone_code(&contact, &device))
    }

    /// The owner compared the code with that member. From now on only the new phone is listened to.
    /// Open payments that involve the lost phone are cancelled.
    pub fn replace_phone(&self, contact: String, device: String) -> Result<(), VaultError> {
        self.act(|e| e.replace_phone(&contact, &device))
    }

    /// This member's words, during a recovery.
    pub fn enter_words(&self, typed: BackupWords) -> Result<(), VaultError> {
        self.act(|e| e.enter_words(typed))
    }
}
