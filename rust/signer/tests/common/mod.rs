//! Simulated phones. They share nothing but the letters this file carries between them.
#![allow(dead_code)]

use bitcoin::consensus::encode::deserialize_hex;
use bitcoin::hashes::Hash;
use bitcoin::secp256k1::{Message, Secp256k1};
use bitcoin::sighash::{Prevouts, SighashCache, TapSighashType};
use bitcoin::{taproot, Address, Amount, Transaction, TxOut};
use phalanx_signer::*;
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use tempfile::TempDir;

/// Stands in for the phone's key hardware: its keys aren't in the app's folder, so copying or
/// restoring the folder doesn't bring them along.
#[derive(Default)]
pub struct Hardware {
    keys: Mutex<BTreeMap<u64, [u8; 32]>>,
    /// Fail this many of the next `store` calls.
    pub broken: AtomicU64,
}

pub struct Keeper {
    pub hardware: Arc<Hardware>,
    file: PathBuf,
}

impl KeyKeeper for Keeper {
    fn load(&self) -> Result<Option<Seal>, KeeperError> {
        let Ok(bytes) = std::fs::read(&self.file) else { return Ok(None) };
        let number = |i: usize| u64::from_be_bytes(bytes[i..i + 8].try_into().unwrap());
        let keys = self.hardware.keys.lock().unwrap();
        let pad = keys.get(&number(0)).ok_or(KeeperError::KeyGone)?;
        let db_key = bytes[16..].iter().zip(pad).map(|(a, b)| a ^ b).collect();
        Ok(Some(Seal { db_key, generation: number(8) }))
    }

    fn store(&self, seal: Seal) -> Result<(), KeeperError> {
        if self.hardware.broken.load(Ordering::SeqCst) > 0 {
            self.hardware.broken.fetch_sub(1, Ordering::SeqCst);
            return Err(KeeperError::Unavailable { reason: "switched off for the test".into() });
        }
        let (id, pad): (u64, [u8; 32]) = rand::random();
        let hidden = seal.db_key.iter().zip(pad).map(|(a, b)| a ^ b);
        let bytes: Vec<u8> =
            [id.to_be_bytes(), seal.generation.to_be_bytes()].concat().into_iter().chain(hidden).collect();
        std::fs::write(&self.file, bytes).unwrap();
        *self.hardware.keys.lock().unwrap() = BTreeMap::from([(id, pad)]);
        Ok(())
    }
}

pub struct Phone {
    pub name: String,
    pub folder: TempDir,
    pub hardware: Arc<Hardware>,
    pub vault: Arc<Vault>,
    pub is_online: bool,
    pub events: Vec<Event>,
}

impl Phone {
    pub fn new(name: &str) -> Self {
        let folder = tempfile::tempdir().unwrap();
        let hardware = Arc::new(Hardware::default());
        let vault = Vault::create(folder.path().to_str().unwrap().into(), keeper(folder.path(), &hardware)).unwrap();
        Self { name: name.into(), folder, hardware, vault, is_online: true, events: vec![] }
    }

    pub fn try_open(&self) -> Result<Arc<Vault>, VaultError> {
        Vault::open(self.folder.path().to_str().unwrap().into(), keeper(self.folder.path(), &self.hardware))
    }

    /// Ends the app without warning, and starts it again.
    pub fn restart(&mut self) {
        self.vault.lock();
        self.vault = self.try_open().unwrap();
    }

    pub fn copy_files(&self) -> TempDir {
        let to = tempfile::tempdir().unwrap();
        copy(self.folder.path(), to.path());
        to
    }

    pub fn restore_files(&self, from: &TempDir) {
        self.vault.lock();
        for file in std::fs::read_dir(self.folder.path()).unwrap() {
            std::fs::remove_file(file.unwrap().path()).unwrap();
        }
        copy(from.path(), self.folder.path());
    }

    pub fn member(&self) -> Member {
        Member { contact: self.name.clone(), device: self.vault.status().unwrap().device }
    }

    pub fn stage(&self) -> Stage {
        self.vault.status().unwrap().stage
    }

    pub fn proposal(&self, id: &str) -> Proposal {
        self.vault.proposals().unwrap().into_iter().find(|p| p.id == id).expect("the proposal is listed")
    }
}

pub fn keeper(folder: &Path, hardware: &Arc<Hardware>) -> Arc<Keeper> {
    Arc::new(Keeper { hardware: hardware.clone(), file: folder.join("seal") })
}

fn copy(from: &Path, to: &Path) {
    for file in std::fs::read_dir(from).unwrap() {
        let file = file.unwrap();
        std::fs::copy(file.path(), to.join(file.file_name())).unwrap();
    }
}

pub struct Group {
    pub phones: Vec<Phone>,
    pub threshold: usize,
}

pub const NAMES: [&str; 5] = ["alice", "bob", "charlie", "dave", "erin"];

impl Group {
    pub fn new(count: usize) -> Self {
        Self { phones: NAMES[..count].iter().map(|n| Phone::new(n)).collect(), threshold: 0 }
    }

    pub fn plan(&mut self, threshold: usize, is_recovery: bool) -> Plan {
        self.threshold = threshold;
        let members = self.phones.iter().map(Phone::member).collect();
        new_plan(Network::Regtest, "Shared".into(), threshold as u16, members, is_recovery).unwrap()
    }

    pub fn join(&mut self, plan: &Plan) {
        for phone in &self.phones {
            phone.vault.join(plan.clone()).unwrap();
        }
    }

    pub fn ready(threshold: usize, count: usize) -> Self {
        let mut group = Self::new(count);
        let plan = group.plan(threshold, false);
        group.join(&plan);
        group.deliver();
        group.confirm();
        group.deliver();
        group.assert_ready();
        group
    }

    pub fn confirm(&self) {
        let codes: Vec<_> = self.phones.iter().map(|p| p.stage()).collect();
        assert!(matches!(&codes[0], Stage::CompareCode { everyone_matches: true, .. }), "{codes:?}");
        assert!(codes.iter().all(|c| *c == codes[0]), "{codes:?}");
        self.phones.iter().for_each(|p| p.vault.confirm_code().unwrap());
    }

    pub fn assert_ready(&self) {
        for phone in &self.phones {
            assert_eq!(phone.stage(), Stage::Ready, "{}: {:?}", phone.name, phone.events);
        }
    }

    /// Carries letters between the phones that are online until none has anything left to say.
    pub fn deliver(&mut self) {
        self.deliver_with(|_, _, bytes| vec![bytes]);
    }

    /// `relay` decides what arrives of each letter: nothing, one copy, several, or something else.
    pub fn deliver_with(&mut self, mut relay: impl FnMut(&str, &str, Vec<u8>) -> Vec<Vec<u8>>) {
        for _ in 0..500 {
            if !self.round(&mut relay) {
                return;
            }
        }
        panic!("the phones never stopped talking");
    }

    /// For when some phones keep writing to others that don't listen.
    pub fn deliver_for_a_while(&mut self) {
        for _ in 0..12 {
            self.round(&mut |_, _, bytes| vec![bytes]);
        }
    }

    /// Lets every phone write to every other once. False if none had anything to say.
    pub fn round(&mut self, relay: &mut impl FnMut(&str, &str, Vec<u8>) -> Vec<Vec<u8>>) -> bool {
        let mut any = false;
        for from in 0..self.phones.len() {
            for to in 0..self.phones.len() {
                if from == to || !self.phones[from].is_online || !self.phones[to].is_online {
                    continue;
                }
                let (a, b) = (&self.phones[from], &self.phones[to]);
                let Some(letter) = a.vault.letter_for(b.name.clone()).unwrap() else { continue };
                any = true;
                for bytes in relay(&a.name, &b.name, letter.bytes) {
                    // An error here is a letter turned away. The tests look at what follows from it.
                    let _ = b.vault.receive(a.name.clone(), bytes);
                }
            }
        }
        for phone in &mut self.phones {
            phone.events.extend(phone.vault.take_events().unwrap());
        }
        any
    }

    pub fn payment(&self, signers: &[usize], sats: u64) -> Payment {
        static COIN: AtomicU64 = AtomicU64::new(1);
        let id = COIN.fetch_add(1, Ordering::SeqCst);
        let coin = |i: u32, chain| Coin { txid: format!("{id:064x}"), vout: i, sats: 60_000, chain, index: i * 3 };
        Payment {
            coins: vec![coin(0, Chain::Receive), coin(1, Chain::Change)],
            to: "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080".into(),
            sats,
            fee_rate: 2,
            change_index: 4,
            signers: signers.iter().map(|i| self.phones[*i].name.clone()).collect(),
        }
    }

    /// Proposes, lets every signer approve, and returns the checked transaction.
    pub fn spend(&mut self, proposer: usize, signers: &[usize]) -> Transaction {
        let payment = self.payment(signers, 70_000);
        let id = self.phones[proposer].vault.propose(payment.clone()).unwrap();
        self.deliver();
        for i in signers {
            self.phones[*i].vault.approve(id.clone()).unwrap();
        }
        self.deliver();
        let signed = self.phones[proposer].proposal(&id).signed_tx.expect("everyone approved");
        self.check(&signed, &payment)
    }

    /// Verifies the signatures with libsecp256k1, against addresses rather than Frostsnap's own data.
    pub fn check(&self, signed: &str, payment: &Payment) -> Transaction {
        let tx: Transaction = deserialize_hex(signed).unwrap();
        let prevouts: Vec<TxOut> = payment
            .coins
            .iter()
            .map(|c| {
                let address: Address<_> = self.phones[0].vault.address(c.chain, c.index).unwrap().parse().unwrap();
                TxOut { value: Amount::from_sat(c.sats), script_pubkey: address.assume_checked().script_pubkey() }
            })
            .collect();
        let mut cache = SighashCache::new(&tx);
        for i in 0..tx.input.len() {
            let hash =
                cache.taproot_key_spend_signature_hash(i, &Prevouts::All(&prevouts), TapSighashType::Default).unwrap();
            let sig = taproot::Signature::from_slice(tx.input[i].witness.nth(0).unwrap()).unwrap();
            let key = bitcoin::XOnlyPublicKey::from_slice(&prevouts[i].script_pubkey.as_bytes()[2..]).unwrap();
            Secp256k1::verification_only()
                .verify_schnorr(&sig.signature, &Message::from_digest(hash.to_byte_array()), &key)
                .expect("a valid signature");
        }
        tx
    }
}

pub fn groups_of(count: usize, size: usize) -> Vec<Vec<usize>> {
    (0u32..1 << count)
        .filter(|m| m.count_ones() as usize == size)
        .map(|m| (0..count).filter(|i| m >> i & 1 == 1).collect())
        .collect()
}
