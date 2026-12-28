//! Setting up, spending and recovering, as the members would.

mod common;
use common::*;
use miniscript::{Descriptor, DescriptorPublicKey};
use phalanx_signer::*;
use std::str::FromStr;

/// Every group that is large enough can spend, whoever starts it, while the others are off.
fn every_group_spends(threshold: usize, count: usize) {
    let mut group = Group::ready(threshold, count);
    for signers in groups_of(count, threshold) {
        for (i, phone) in group.phones.iter_mut().enumerate() {
            phone.is_online = signers.contains(&i);
        }
        for proposer in &signers {
            group.spend(*proposer, &signers);
        }
    }
}

#[test]
fn every_group_spends_2_of_2() {
    every_group_spends(2, 2);
}

#[test]
fn every_group_spends_2_of_3() {
    every_group_spends(2, 3);
}

#[test]
fn every_group_spends_3_of_5() {
    every_group_spends(3, 5);
}

#[test]
fn every_phone_derives_the_same_addresses_as_independent_software() {
    let group = Group::ready(2, 3);
    let all: Vec<_> = group.phones.iter().map(|p| p.vault.descriptors().unwrap()).collect();
    assert!(all.iter().all(|d| *d == all[0]));
    for (chain, text) in [(Chain::Receive, &all[0].receive), (Chain::Change, &all[0].change)] {
        // Parsing also checks the checksum.
        let descriptor = Descriptor::<DescriptorPublicKey>::from_str(text).unwrap();
        for i in 0..20 {
            let expected = descriptor.at_derivation_index(i).unwrap().address(bitcoin::Network::Regtest).unwrap();
            for phone in &group.phones {
                assert_eq!(phone.vault.address(chain, i).unwrap(), expected.to_string());
            }
        }
    }
}

#[test]
fn a_proposer_need_not_sign() {
    let mut group = Group::ready(2, 3);
    group.spend(0, &[1, 2]);
}

#[test]
fn a_signer_sees_what_it_would_sign() {
    let mut group = Group::ready(2, 3);
    let payment = group.payment(&[0, 1], 70_000);
    let quote = group.phones[0].vault.quote(payment.clone()).unwrap();
    assert!(group.phones[0].vault.proposals().unwrap().is_empty(), "asking the price proposes nothing");
    let id = group.phones[0].vault.propose(payment.clone()).unwrap();
    group.deliver();
    let seen = group.phones[1].proposal(&id);
    assert_eq!(seen, group.phones[0].proposal(&id));
    assert_eq!((seen.proposer.as_str(), &seen.coins), ("alice", &payment.coins));
    let [paid, change] = &seen.outputs[..] else { panic!("{:?}", seen.outputs) };
    assert_eq!((paid.address.as_ref(), paid.sats, &paid.owner), (Some(&payment.to), 70_000, &OutputOwner::SomeoneElse));
    assert_eq!(change.owner, OutputOwner::Change { index: 4 });
    assert_eq!(120_000, paid.sats + change.sats + seen.fee_sats);
    assert_eq!(quote, Quote { fee_sats: seen.fee_sats, change_sats: change.sats });
    assert!((2.0..2.1).contains(&seen.fee_rate), "{}", seen.fee_rate);
    assert_eq!(group.phones[1].events.last(), Some(&Event::ApprovalAsked { id, contact: "alice".into() }));
    assert!(group.phones[2].vault.proposals().unwrap().is_empty(), "charlie wasn't asked");
}

#[test]
fn small_change_goes_to_the_fee() {
    let mut group = Group::ready(2, 2);
    let mut payment = group.payment(&[0, 1], 119_500);
    assert_eq!(group.phones[0].vault.quote(payment.clone()), Ok(Quote { fee_sats: 500, change_sats: 0 }));
    let id = group.phones[0].vault.propose(payment.clone()).unwrap();
    group.deliver();
    let seen = group.phones[1].proposal(&id);
    assert_eq!((seen.outputs.len(), seen.fee_sats), (1, 500));
    payment.sats = 119_900;
    assert_eq!(group.phones[0].vault.quote(payment.clone()), Err(VaultError::NotEnough));
    assert_eq!(group.phones[0].vault.propose(payment), Err(VaultError::NotEnough));
}

#[test]
fn one_refusal_stops_a_payment_and_others_can_still_spend() {
    let mut group = Group::ready(2, 3);
    let id = group.phones[0].vault.propose(group.payment(&[0, 1], 70_000)).unwrap();
    group.deliver();
    group.phones[0].vault.approve(id.clone()).unwrap();
    group.phones[1].vault.refuse(id.clone()).unwrap();
    group.deliver();
    let mine = group.phones[0].proposal(&id);
    assert_eq!((mine.signed_tx, mine.refused_by), (None, vec!["bob".to_string()]));
    assert_eq!(group.phones[1].vault.approve(id.clone()), Err(VaultError::NoSuchProposal));
    group.phones[0].vault.cancel(id).unwrap();
    group.deliver();
    group.spend(0, &[0, 2]);
    group.spend(0, &[0, 1]);
}

#[test]
fn a_cancelled_proposal_can_no_longer_be_approved() {
    let mut group = Group::ready(2, 2);
    let id = group.phones[0].vault.propose(group.payment(&[0, 1], 70_000)).unwrap();
    group.deliver();
    group.phones[0].vault.cancel(id.clone()).unwrap();
    group.deliver();
    assert_eq!(group.phones[1].proposal(&id).my_answer, Answer::Withdrawn);
    assert_eq!(group.phones[1].vault.approve(id.clone()), Err(VaultError::NoSuchProposal));
    group.phones[1].vault.forget(id).unwrap();
    assert!(group.phones[1].vault.proposals().unwrap().is_empty());
}

#[test]
fn several_proposals_can_be_open_at_once() {
    let mut group = Group::ready(2, 3);
    let mut open = vec![];
    for proposer in [0, 1, 0, 1, 0, 1] {
        let payment = group.payment(&[0, 1], 50_000 + open.len() as u64);
        open.push((proposer, group.phones[proposer].vault.propose(payment.clone()).unwrap(), payment));
    }
    assert!(group.phones[0].vault.propose(group.payment(&[0, 1], 1_000)).is_err(), "a fourth would need more nonces");
    group.deliver();
    // Answered in a different order from the one they were made in.
    for (_, id, _) in open.iter().rev() {
        group.phones[0].vault.approve(id.clone()).unwrap();
        group.phones[1].vault.approve(id.clone()).unwrap();
    }
    group.deliver();
    for (proposer, id, payment) in open {
        let signed = group.phones[proposer].proposal(&id).signed_tx.unwrap();
        group.check(&signed, &payment);
        group.phones[proposer].vault.forget(id).unwrap();
    }
}

#[test]
fn nonces_last_through_many_refusals() {
    let mut group = Group::ready(2, 2);
    for _ in 0..60 {
        let id = group.phones[0].vault.propose(group.payment(&[0, 1], 70_000)).unwrap();
        group.deliver();
        group.phones[1].vault.refuse(id.clone()).unwrap();
        group.deliver();
        group.phones[0].vault.cancel(id).unwrap();
        group.deliver();
    }
    group.spend(0, &[0, 1]);
}

#[test]
fn addresses_for_other_networks_are_turned_down() {
    let group = Group::ready(2, 2);
    for to in ["bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx", "nonsense"] {
        let payment = Payment { to: to.into(), ..group.payment(&[0, 1], 70_000) };
        assert!(matches!(group.phones[0].vault.propose(payment), Err(VaultError::Invalid { .. })), "{to}");
    }
}

#[test]
fn written_words_are_checked() {
    let group = Group::ready(2, 3);
    let vault = &group.phones[0].vault;
    let words = vault.backup_words().unwrap();
    assert_eq!((words.share_number, words.words.len()), (1, 25));
    assert!(!vault.status().unwrap().is_backup_checked);
    assert_eq!(vault.check_backup(group.phones[1].vault.backup_words().unwrap()), Ok(false));
    let mut wrong = words.clone();
    wrong.words.swap(3, 4);
    assert_eq!(vault.check_backup(wrong), Err(VaultError::WrongWords));
    assert!(!vault.status().unwrap().is_backup_checked);
    let typed = words.words.iter().map(|w| format!(" {} ", w.to_lowercase())).collect();
    assert_eq!(vault.check_backup(BackupWords { words: typed, ..words }), Ok(true));
    assert!(vault.status().unwrap().is_backup_checked);
}

fn recover(threshold: usize, count: usize, survivors: &[usize]) {
    let old = Group::ready(threshold, count);
    let words: Vec<_> = survivors.iter().map(|i| old.phones[*i].vault.backup_words().unwrap()).collect();
    let descriptors = old.phones[0].vault.descriptors().unwrap();
    drop(old);

    let mut new = Group::new(survivors.len());
    let plan = new.plan(threshold, true);
    new.join(&plan);
    new.deliver();
    for (i, (phone, words)) in new.phones.iter_mut().zip(words).enumerate() {
        assert_eq!(phone.stage(), Stage::EnterWords);
        phone.vault.enter_words(words).unwrap();
        if i > 0 {
            phone.restart(); // the typed words survive it
        }
    }
    new.deliver();
    new.assert_ready();
    for phone in &new.phones {
        assert_eq!(phone.vault.descriptors().unwrap(), descriptors);
    }
    for signers in groups_of(survivors.len(), threshold) {
        new.spend(signers[0], &signers);
    }
}

#[test]
fn two_written_backups_bring_back_a_2_of_3_wallet_without_its_organiser() {
    recover(2, 3, &[1, 2]);
}

#[test]
fn all_backups_bring_back_a_2_of_2_wallet() {
    recover(2, 2, &[1, 0]);
}

#[test]
fn four_backups_bring_back_a_3_of_5_wallet() {
    recover(3, 5, &[4, 1, 2, 3]);
}

#[test]
fn words_from_different_wallets_dont_mix() {
    let (a, b) = (Group::ready(2, 2), Group::ready(2, 2));
    let mut new = Group::new(2);
    let plan = new.plan(2, true);
    new.join(&plan);
    new.deliver();
    new.phones[0].vault.enter_words(a.phones[0].vault.backup_words().unwrap()).unwrap();
    new.phones[1].vault.enter_words(b.phones[1].vault.backup_words().unwrap()).unwrap();
    new.deliver();
    for phone in &new.phones {
        assert!(matches!(phone.stage(), Stage::Failed { .. }), "{:?}", phone.stage());
    }
}
