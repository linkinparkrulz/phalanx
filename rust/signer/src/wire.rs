//! What members agree on and send each other.

use crate::{VaultError, WalletRecord};
use bincode::{Decode, Encode};
use bitcoin::hashes::{sha256, Hash};
use frostsnap_core::message::{CoordinatorToDeviceMessage, DeviceToCoordinatorMessage};
use frostsnap_core::DeviceId;
use rand::{rngs::OsRng, RngCore};
use std::collections::BTreeSet;

const VERSION: u8 = 1;
/// Larger than any real letter. Key generation for five people is about 13 kB in total.
const MAX_BYTES: usize = 1 << 20;

pub(crate) fn encode<T: Encode>(value: &T) -> Vec<u8> {
    bincode::encode_to_vec(value, bincode::config::standard()).expect("our own types always encode")
}

pub(crate) fn decode<T: Decode<()>>(bytes: &[u8]) -> Result<T, VaultError> {
    let config = bincode::config::standard().with_limit::<MAX_BYTES>();
    match bincode::decode_from_slice(bytes, config) {
        Ok((value, used)) if used == bytes.len() => Ok(value),
        Ok(_) => Err(VaultError::refused("the message has extra bytes")),
        Err(e) => Err(VaultError::refused(format!("the message can't be read: {e}"))),
    }
}

/// Mainnet is missing on purpose: it stays out until an independent review.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Encode, Decode, uniffi::Enum)]
pub enum Network {
    Testnet4,
    Regtest,
}

impl Network {
    pub(crate) fn bitcoin(self) -> bitcoin::Network {
        match self {
            Network::Testnet4 => bitcoin::Network::Testnet4,
            Network::Regtest => bitcoin::Network::Regtest,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Encode, Decode, uniffi::Record)]
pub struct Member {
    /// Whom the messaging service delivers to and vouches for, such as a payment code.
    pub contact: String,
    /// That member's [`crate::Vault::device_id`] for this wallet.
    pub device: String,
}

/// What everyone agrees to before setup starts. The first member organises the setup, and has no
/// special role afterwards.
#[derive(Clone, Debug, PartialEq, Eq, Encode, Decode, uniffi::Record)]
pub struct Plan {
    /// 16 random bytes that separate this setup's messages from any other's.
    pub setup_id: Vec<u8>,
    pub network: Network,
    pub name: String,
    pub threshold: u16,
    pub members: Vec<Member>,
    /// The members bring back an existing wallet from their written words.
    pub is_recovery: bool,
}

#[uniffi::export]
pub fn new_plan(
    network: Network,
    name: String,
    threshold: u16,
    members: Vec<Member>,
    is_recovery: bool,
) -> Result<Plan, VaultError> {
    let mut setup_id = vec![0; 16];
    OsRng.fill_bytes(&mut setup_id);
    let plan = Plan { setup_id, network, name, threshold, members, is_recovery };
    plan.check()?;
    Ok(plan)
}

/// For sending in an invitation.
#[uniffi::export]
pub fn plan_to_bytes(plan: Plan) -> Vec<u8> {
    encode(&plan)
}

#[uniffi::export]
pub fn plan_from_bytes(bytes: Vec<u8>) -> Result<Plan, VaultError> {
    let plan: Plan = decode(&bytes)?;
    plan.check()?;
    Ok(plan)
}

/// For a backup file. Begins with its format's version.
#[uniffi::export]
pub fn record_to_bytes(record: WalletRecord) -> Vec<u8> {
    encode(&(VERSION, record))
}

#[uniffi::export]
pub fn record_from_bytes(bytes: Vec<u8>) -> Result<WalletRecord, VaultError> {
    if bytes.first() != Some(&VERSION) {
        return Err(VaultError::invalid("this backup is from a different app version"));
    }
    let (_, record): (u8, WalletRecord) = decode(&bytes)?;
    record.plan.check()?;
    Ok(record)
}

impl Plan {
    pub(crate) fn check(&self) -> Result<(), VaultError> {
        let n = self.members.len();
        let size_ok = if self.is_recovery {
            // Members whose words are lost can't take part, so there may be as few as the threshold.
            matches!((self.threshold, n), (2, 2..=3) | (3, 3..=5))
        } else {
            matches!((self.threshold, n), (2, 2..=3) | (3, 5))
        };
        if !size_ok {
            return Err(VaultError::invalid("choose 2 of 2, 2 of 3 or 3 of 5"));
        }
        if self.setup_id.len() != 16 {
            return Err(VaultError::invalid("the setup id must be 16 bytes"));
        }
        if self.name.trim().is_empty() || self.name.chars().count() > 40 {
            return Err(VaultError::invalid("the wallet name must have 1 to 40 characters"));
        }
        let contacts: BTreeSet<_> = self.members.iter().map(|m| &m.contact).collect();
        let devices = self.members.iter().map(Member::id).collect::<Result<BTreeSet<_>, _>>()?;
        if contacts.len() != n || devices.len() != n {
            return Err(VaultError::invalid("the same member is listed twice"));
        }
        Ok(())
    }

    pub(crate) fn hash(&self) -> [u8; 32] {
        sha256::Hash::hash(&encode(self)).to_byte_array()
    }

    pub(crate) fn devices(&self) -> Vec<DeviceId> {
        self.members.iter().map(|m| m.id().expect("checked")).collect()
    }

    pub(crate) fn device_of(&self, contact: &str) -> Option<DeviceId> {
        self.members.iter().find(|m| m.contact == contact).map(|m| m.id().expect("checked"))
    }

    pub(crate) fn contact_of(&self, device: DeviceId) -> Option<String> {
        self.members.iter().find(|m| m.id().expect("checked") == device).map(|m| m.contact.clone())
    }
}

impl Member {
    fn id(&self) -> Result<DeviceId, VaultError> {
        self.device.parse().map_err(|_| VaultError::invalid("a member's device id isn't valid"))
    }
}

/// Everything not yet acknowledged, in order, so a lost letter is repaired by the next one.
#[derive(Encode, Decode)]
pub(crate) struct Letter {
    version: u8,
    pub setup_id: [u8; 16],
    pub network: Network,
    pub from: DeviceId,
    pub to: DeviceId,
    /// The last item received from the other side.
    pub ack: u64,
    pub items: Vec<(u64, Vec<u8>)>,
}

impl Letter {
    pub fn new(plan: &Plan, from: DeviceId, to: DeviceId, ack: u64, items: Vec<(u64, Vec<u8>)>) -> Self {
        let setup_id = plan.setup_id.clone().try_into().expect("checked");
        Self { version: VERSION, setup_id, network: plan.network, from, to, ack, items }
    }

    pub fn open(bytes: &[u8]) -> Result<Self, VaultError> {
        let letter: Self = decode(bytes)?;
        if letter.version != VERSION {
            return Err(VaultError::refused("the message is from a different app version"));
        }
        Ok(letter)
    }
}

/// One item in a letter. Every phone has both of Frostsnap's roles: a signer that holds the share,
/// and a coordinator that proposes and collects.
#[derive(Encode, Decode)]
pub(crate) enum Body {
    ToSigner(Box<CoordinatorToDeviceMessage>),
    ToCoordinator(Box<DeviceToCoordinatorMessage>),
    /// "This is my own key, and this is the setup I saw."
    Vouch {
        plan: [u8; 32],
        session: [u8; 32],
    },
    /// "My share is saved."
    Joined,
    /// "I can't finish this setup."
    Abort,
    Refused {
        id: [u8; 32],
    },
    Cancelled {
        id: [u8; 32],
    },
}
