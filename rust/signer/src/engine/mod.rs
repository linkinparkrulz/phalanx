//! The state behind a [`crate::Vault`]. Every public action runs inside one database transaction,
//! opened and closed by [`crate::Vault`].

mod backup;
mod letters;
mod proposals;
mod replace;
mod setup;

use crate::keeper::{KeyKeeper, Seal};
use crate::store::{Log, Store};
use crate::vault::*;
use crate::wire::{decode, encode, Body, Letter, Plan};
use bitcoin::hashes::{sha256, Hash, HashEngine, Hmac, HmacEngine};
use bitcoin::secp256k1::{self, Secp256k1};
use bitcoin::sighash::{Prevouts, SighashCache, TapSighashType};
use bitcoin::{taproot, Address, Amount, OutPoint, ScriptBuf, Sequence, Transaction, TxOut, XOnlyPublicKey};
use frost_backup::ShareBackup;
use frostsnap_core::bitcoin_transaction::{LocalSpk, PushInput, SpkOwner, TransactionTemplate};
use frostsnap_core::coordinator::{
    restoration::{RecoverShare, ToUserRestoration as CoordinatorRestoration},
    BeginKeygen, CoordAccessStructure, CoordinatorSend, CoordinatorToUserKeyGenMessage, CoordinatorToUserMessage,
    CoordinatorToUserSigningMessage, FrostCoordinator, SignSession, MIN_NONCES_BEFORE_REQUEST,
};
use frostsnap_core::device::{
    restoration::{EnterBackupPhase, ToUserRestoration as SignerRestoration},
    DevicePrf, DeviceToUserMessage, FrostSigner, KeyGenPhase3, KeyPurpose, SignPhase1, NONCE_BATCH_SIZE,
};
use frostsnap_core::device_nonces::{AbSlots, NonceStreamSlot, SecretNonceSlot};
use frostsnap_core::message::{
    signing::{CoordinatorSigning, DeviceSigning},
    ConsolidateBackup, CoordinatorRestoration as RestoreRequest, CoordinatorToDeviceMessage, DeviceSend, HeldShare2,
    Keygen, RequestSign,
};
use frostsnap_core::schnorr_fun::frost::{ShareIndex, SharedKey};
use frostsnap_core::schnorr_fun::fun::{marker::Public, KeyPair, Scalar};
use frostsnap_core::tweak::{AppTweakKind, BitcoinBip32Path, Keychain, NormalIndex};
use frostsnap_core::{
    AccessStructureRef, DeviceId, EnterPhysicalId, MasterAppkey, RestorationId, SignSessionId, SymmetricKey, Versioned,
    WireSignTask,
};
use rand::{rngs::OsRng, RngCore};
use std::collections::{BTreeMap, BTreeSet, VecDeque};
use std::path::Path;
use std::str::FromStr;
use std::sync::{Arc, Mutex};
use zeroize::{Zeroize, ZeroizeOnDrop, Zeroizing};

use backup::parse_words;
use proposals::*;

type Res<T> = Result<T, VaultError>;

/// How many proposals one member can have open at a time.
const STREAMS: usize = 3;
/// Every member may open streams here, so a full wallet never pushes another member's out.
const SLOTS: usize = 5 * STREAMS;
/// Outputs below this aren't relayed by the Bitcoin network.
const DUST: u64 = 330;
const MAX_SATS: u64 = 21_000_000 * 100_000_000;

/// A place for one nonce stream. The bytes reach the database at the end of the transaction, before
/// any signature leaves the vault.
#[derive(Clone, Default)]
struct Slot(Arc<Mutex<SlotState>>);

#[derive(Default)]
struct SlotState {
    bytes: Zeroizing<Vec<u8>>,
    changed: bool,
    nonces_used: bool,
}

impl Slot {
    fn saved(bytes: Vec<u8>) -> Self {
        Self(Arc::new(Mutex::new(SlotState { bytes: Zeroizing::new(bytes), ..Default::default() })))
    }
    /// Destroys the secret that all of this stream's nonces come from.
    fn erase(&self) {
        let mut state = self.0.lock().unwrap();
        state.changed = true;
        state.bytes = Zeroizing::new(vec![]);
    }
}

impl std::fmt::Debug for Slot {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Slot")
    }
}

impl NonceStreamSlot for Slot {
    fn read_slot_versioned(&mut self) -> Option<Versioned<SecretNonceSlot>> {
        let state = self.0.lock().unwrap();
        (!state.bytes.is_empty()).then(|| decode(&state.bytes).expect("a nonce slot can't be read"))
    }
    fn write_slot_versioned(&mut self, value: Versioned<&SecretNonceSlot>) {
        let mut state = self.0.lock().unwrap();
        // The first write only makes a random seed. Any later one moves past used nonces.
        state.nonces_used |= !state.bytes.is_empty();
        state.changed = true;
        state.bytes = Zeroizing::new(encode(&value));
    }
}

#[derive(Zeroize, ZeroizeOnDrop)]
struct Secrets {
    device: [u8; 32],
    derivation: [u8; 32],
    app: [u8; 32],
}

/// Frostsnap derives share encryption keys and nonce seeds from this.
struct Prf<'a>(&'a [u8; 32]);
impl DevicePrf for Prf<'_> {
    fn prf(&mut self, message: &[&[u8]]) -> [u8; 32] {
        let mut engine = HmacEngine::<sha256::Hash>::new(self.0);
        message.iter().for_each(|part| engine.input(part));
        *Hmac::<sha256::Hash>::from_engine(engine).as_byte_array()
    }
}

pub(crate) struct Engine {
    pub db: Store,
    keeper: Arc<dyn KeyKeeper>,
    db_key: Zeroizing<Vec<u8>>,
    generation: u64,
    secrets: Secrets,
    slots: Vec<Slot>,
    signer: FrostSigner<Slot>,
    coordinator: FrostCoordinator,
    plan: Option<Plan>,
    /// What this phone's two roles still have to say to each other.
    local: VecDeque<Body>,
    events: Vec<Event>,
    /// Contacts whose last letter hasn't been acknowledged yet.
    owes_ack: BTreeSet<String>,

    // Key generation lives in memory only, so a restart in the middle ends it.
    check: Option<Box<KeyGenPhase3>>,
    session: Option<[u8; 32]>,
    vouches: BTreeMap<String, [u8; 32]>,

    enter: Option<EnterBackupPhase>,
    shown: Option<ShareBackup>,
    requests: BTreeMap<SignSessionId, (String, Box<SignPhase1>)>,
}

fn random() -> [u8; 32] {
    let mut bytes = [0; 32];
    OsRng.fill_bytes(&mut bytes);
    bytes
}

fn short_code(of: &[u8]) -> String {
    let hash = sha256::Hash::hash(of).to_string().to_uppercase();
    [&hash[..4], &hash[4..8], &hash[8..12], &hash[12..16]].join(" ")
}

fn refused(e: impl ToString) -> VaultError {
    VaultError::refused(e.to_string())
}

fn invalid(reason: &str) -> VaultError {
    VaultError::invalid(reason)
}

impl Engine {
    pub fn create(file: &Path, keeper: Arc<dyn KeyKeeper>) -> Res<Self> {
        if file.metadata().is_ok_and(|m| m.len() > 0) {
            if let Some(seal) = keeper.load()? {
                if Store::open(file, &seal.db_key)?.is_set_up()? {
                    return Err(VaultError::AlreadyExists);
                }
            }
            // Nothing was ever finished here, or nothing that could still be read.
            return Err(VaultError::Unfinished);
        }
        let db_key = Zeroizing::new(random().to_vec());
        keeper.store(Seal { db_key: db_key.to_vec(), generation: 1 })?;
        let db = Store::open(file, &db_key)?;
        db.begin()?;
        db.create_tables()?;
        db.set("generation", &1u64.to_be_bytes())?;
        let device = loop {
            let bytes = random();
            if Scalar::<frostsnap_core::schnorr_fun::fun::marker::Secret, _>::from_bytes(bytes)
                .is_some_and(|s| s.non_zero().is_some())
            {
                break bytes;
            }
        };
        for (name, value) in [("device", device), ("derivation", random()), ("app", random())] {
            db.set(name, &value)?;
        }
        db.commit()?;
        Self::load(db, keeper, db_key, 1)
    }

    pub fn open(file: &Path, keeper: Arc<dyn KeyKeeper>) -> Res<Self> {
        if !file.metadata().is_ok_and(|m| m.len() > 0) {
            return Err(VaultError::NotFound);
        }
        let seal = keeper.load()?.ok_or(VaultError::OldCopy)?;
        let db_key = Zeroizing::new(seal.db_key.clone());
        let db = Store::open(file, &db_key)?;
        if !db.is_set_up()? {
            return Err(VaultError::Unfinished);
        }
        db.check_format()?;
        let generation = u64::from_be_bytes(db.secret::<8>("generation")?);
        if generation == seal.generation + 1 {
            // The app stopped after saving a signature and before replacing the key. The signature
            // hasn't left the vault, so finish the job now.
            keeper.store(Seal { db_key: db_key.to_vec(), generation })?;
        } else if generation != seal.generation {
            return Err(VaultError::OldCopy);
        }
        let mut engine = Self::load(db, keeper, db_key, generation)?;
        engine.db.begin()?;
        engine.resume()?;
        engine.save()?;
        Ok(engine)
    }

    fn load(db: Store, keeper: Arc<dyn KeyKeeper>, db_key: Zeroizing<Vec<u8>>, generation: u64) -> Res<Self> {
        let secrets =
            Secrets { device: db.secret("device")?, derivation: db.secret("derivation")?, app: db.secret("app")? };
        let damaged = || VaultError::Storage { reason: "the saved wallet is damaged".into() };
        let slots = (0..SLOTS).map(|i| Ok(Slot::saved(db.slot(i)?))).collect::<Res<Vec<_>>>()?;
        let secret = Scalar::from_bytes(secrets.device).and_then(|s| s.non_zero()).ok_or_else(damaged)?;
        let mut signer = FrostSigner::new(KeyPair::new(secret), AbSlots::new(slots.clone()));
        for m in db.log(Log::Signer)? {
            signer.apply_mutation(decode(&m)?);
        }
        let mut coordinator = FrostCoordinator::new();
        for m in db.log(Log::Coordinator)? {
            coordinator.apply_mutation(decode(&m)?);
        }
        let plan = db.get("plan")?.map(|b| decode::<Plan>(&b)).transpose()?;
        Ok(Self {
            db,
            keeper,
            db_key,
            generation,
            secrets,
            slots,
            signer,
            coordinator,
            plan,
            local: VecDeque::new(),
            events: vec![],
            owes_ack: BTreeSet::new(),
            check: None,
            session: None,
            vouches: BTreeMap::new(),
            enter: None,
            shown: None,
            requests: BTreeMap::new(),
        })
    }

    /// Picks up what a restart interrupted.
    fn resume(&mut self) -> Res<()> {
        if let Some(plan) = self.plan.clone() {
            // Which letters were still unanswered isn't saved, so answer everyone once.
            self.owes_ack.extend(self.others()?);
            if self.share().is_none() && self.failure()?.is_none() {
                let lead_restarted = plan.is_recovery && self.is_organiser();
                if lead_restarted || self.db.has("keygen_begun")? {
                    self.fail("The app closed during setup. Start again with a new invitation.")?;
                } else if let Some(id) = self.db.get("enter_id")? {
                    self.enter = Some(EnterBackupPhase { enter_physical_id: decode::<EnterPhysicalId>(&id)? });
                    self.use_words(false)?;
                }
            }
        }
        if self.is_ready()? {
            self.load_requests()?;
        }
        Ok(())
    }

    /// Ends a transaction: writes what changed, then makes every older copy useless if nonces were
    /// used. Nothing the caller did may leave the vault until this returns.
    pub fn save(&mut self) -> Res<()> {
        let mut nonces_used = false;
        for (i, slot) in self.slots.iter().enumerate() {
            let mut slot = slot.0.lock().unwrap();
            if slot.changed {
                self.db.set_slot(i, &slot.bytes)?;
            }
            nonces_used |= slot.nonces_used;
            (slot.changed, slot.nonces_used) = (false, false);
        }
        for m in self.signer.staged_mutations().drain(..) {
            self.db.append(Log::Signer, &Zeroizing::new(encode(&m)))?;
        }
        for m in self.coordinator.take_staged_mutations() {
            self.db.append(Log::Coordinator, &encode(&m.mutation))?;
        }
        if nonces_used {
            self.generation += 1;
            self.db.set("generation", &self.generation.to_be_bytes())?;
        }
        self.db.commit()?;
        if nonces_used {
            self.keeper.store(Seal { db_key: self.db_key.to_vec(), generation: self.generation })?;
        }
        Ok(())
    }

    pub fn take_events(&mut self) -> Vec<Event> {
        std::mem::take(&mut self.events)
    }
}

impl Engine {
    pub fn me(&self) -> DeviceId {
        self.signer.device_id()
    }
    fn app_key(&self) -> SymmetricKey {
        SymmetricKey(self.secrets.app)
    }
    fn plan(&self) -> Res<&Plan> {
        self.plan.as_ref().ok_or(VaultError::NoPlan)
    }
    fn is_organiser(&self) -> bool {
        self.plan.as_ref().is_some_and(|p| p.devices()[0] == self.me())
    }
    fn purpose(&self) -> Res<KeyPurpose> {
        Ok(KeyPurpose::Bitcoin(self.plan()?.network.bitcoin()))
    }
    fn others(&self) -> Res<Vec<String>> {
        let me = self.me();
        let plan = self.plan()?;
        Ok(plan.devices().into_iter().filter(|d| *d != me).filter_map(|d| plan.contact_of(d)).collect())
    }
    /// The share this phone's signer holds.
    fn share(&self) -> Option<HeldShare2> {
        self.signer.held_shares().find(|s| !s.needs_consolidation)
    }
    fn wallet(&self) -> Option<(MasterAppkey, CoordAccessStructure)> {
        let key = self.coordinator.iter_keys().next()?;
        Some((key.complete_key.master_appkey, key.access_structures().next()?))
    }
    fn failure(&self) -> Res<Option<String>> {
        Ok(self.db.get("failed")?.map(|b| String::from_utf8_lossy(&b).into_owned()))
    }
    fn is_ready(&self) -> Res<bool> {
        self.db.has("ready")
    }
    fn ready(&self) -> Res<(MasterAppkey, CoordAccessStructure)> {
        if !self.is_ready()? {
            return Err(VaultError::NotReady);
        }
        self.wallet().ok_or(VaultError::NotReady)
    }

    /// Also a restored one that nobody has accepted yet. It can't sign, but may already hold coins.
    fn existing(&self) -> Res<(MasterAppkey, CoordAccessStructure)> {
        if !self.db.has("restored")? {
            return self.ready();
        }
        self.wallet().ok_or(VaultError::NotReady)
    }

    pub fn status(&self) -> Res<Status> {
        let stage = if let Some(reason) = self.failure()? {
            Stage::Failed { reason }
        } else if self.plan.is_none() {
            Stage::NoPlan
        } else if self.is_ready()? {
            Stage::Ready
        } else if self.share().is_some() || self.db.has("confirmed")? {
            Stage::Linking
        } else if self.plan()?.is_recovery {
            if self.db.has("words")? {
                Stage::Linking
            } else {
                Stage::EnterWords
            }
        } else if let Some(session) = self.session {
            Stage::CompareCode { code: self.code(session)?, everyone_matches: self.all_vouched()? }
        } else {
            Stage::MakingKeys
        };
        Ok(Status {
            device: self.me().to_string(),
            plan: self.plan.clone(),
            stage,
            is_backup_checked: self.db.has("backup_checked")?,
            generation: self.generation,
            linked: if self.plan.is_some() { self.linked()? } else { vec![] },
        })
    }

    /// Short enough to read out. The full hashes are compared by the phones themselves.
    fn code(&self, session: [u8; 32]) -> Res<String> {
        Ok(short_code(&[self.plan()?.hash(), session].concat()))
    }

    fn spk(&self, keychain: Chain, index: u32) -> Res<LocalSpk> {
        let (master_appkey, _) = self.existing()?;
        let index = NormalIndex::new(index).ok_or_else(|| invalid("the address number is too large"))?;
        let bip32_path = match keychain {
            Chain::Receive => BitcoinBip32Path::external(index),
            Chain::Change => BitcoinBip32Path::internal(index),
        };
        Ok(LocalSpk { master_appkey, bip32_path })
    }

    pub fn address(&self, keychain: Chain, index: u32) -> Res<String> {
        let spk = self.spk(keychain, index)?.spk();
        let network = self.plan()?.network.bitcoin();
        Ok(Address::from_script(&spk, network).map_err(refused)?.to_string())
    }

    pub fn descriptors(&self) -> Res<Descriptors> {
        let app = self.existing()?.0.derive_appkey(AppTweakKind::Bitcoin);
        let xpub = app.derive_bip32([0u32, 0]).to_bitcoin_xpub_with_lies(bitcoin::NetworkKind::Test);
        let origin = app.fingerprint();
        let make = |chain: u8| -> Res<String> {
            let text = format!("tr([{origin}/0/0]{xpub}/{chain}/*)");
            let sum = miniscript::descriptor::checksum::desc_checksum(&text).map_err(refused)?;
            Ok(format!("{text}#{sum}"))
        };
        Ok(Descriptors { receive: make(0)?, change: make(1)? })
    }
}

#[cfg(test)]
impl Engine {
    pub fn master_appkey(&self) -> MasterAppkey {
        self.ready().unwrap().0
    }
    pub fn a_stream_of(&self, contact: &str) -> frostsnap_core::nonce_stream::NonceStreamId {
        frostsnap_core::nonce_stream::NonceStreamId(self.db.a_stream_of(contact).try_into().unwrap())
    }
    pub fn ask_backup_of(&mut self, contact: &str) -> CoordinatorToDeviceMessage {
        let device = self.plan().unwrap().device_of(contact).unwrap();
        let (access, key) = (self.ready().unwrap().1.access_structure_ref(), self.app_key());
        match self.coordinator.request_device_display_backup(device, access, key).unwrap().remove(0) {
            CoordinatorSend::ToDevice { message, .. } => message,
            CoordinatorSend::ToUser(_) => panic!("not a message"),
        }
    }
}
