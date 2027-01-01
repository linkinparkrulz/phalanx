//! One member's part of a Yumitori wallet: joining, signing, backup and encrypted storage.
//!
//! A [`Vault`] holds one share of one wallet. It speaks to the other members only through sealed-up
//! letters ([`Vault::letter_for`] and [`Vault::receive`]), so any messaging service can carry them.
//! The service must encrypt the letters and prove who sent them; the vault does neither.
//!
//! The cryptography is Frostsnap's. This crate adds what an app needs around it: storage that
//! survives crashes, a refusal to sign from an old copy of that storage, ordered delivery, and
//! checks on what the other members ask for.
//!
//! Test networks only. [`Network`] has no mainnet value, so nothing here can make a mainnet wallet.

mod backup_file;
mod engine;
mod keeper;
mod store;
mod vault;
mod wire;

#[cfg(test)]
extern crate self as phalanx_signer;
#[cfg(test)]
mod hostile_tests;

pub use backup_file::*;
pub use keeper::{KeeperError, KeyKeeper, Seal};
pub use vault::*;
pub use wire::{new_plan, plan_from_bytes, plan_to_bytes, record_from_bytes, record_to_bytes, Member, Network, Plan};

uniffi::setup_scaffolding!();
