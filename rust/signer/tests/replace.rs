//! One member loses a phone and comes back on a new one. The others keep theirs.

mod common;
use common::*;
use phalanx_signer::*;

struct Backup {
    record: WalletRecord,
    words: BackupWords,
}

fn backup(phone: &Phone) -> Backup {
    Backup { record: phone.vault.wallet_record().unwrap(), words: phone.vault.backup_words().unwrap() }
}

/// Swaps in a new phone restored from the backup, and returns the lost one.
fn lose(group: &mut Group, who: usize, backup: Backup) -> Phone {
    let new = Phone::new(&group.phones[who].name);
    new.vault.restore(backup.record, backup.words).unwrap();
    std::mem::replace(&mut group.phones[who], new)
}

fn accept(group: &Group, who: usize, by: usize) {
    let (new, name) = (&group.phones[who], group.phones[who].name.clone());
    let device = new.vault.status().unwrap().device;
    let theirs = new.vault.phone_code(name.clone(), device.clone()).unwrap();
    let vault = &group.phones[by].vault;
    assert_eq!(vault.phone_code(name.clone(), device.clone()).unwrap(), theirs);
    vault.replace_phone(name, device).unwrap();
}

fn accept_by_all(group: &Group, who: usize) {
    (0..group.phones.len()).filter(|i| *i != who).for_each(|by| accept(group, who, by));
}

fn everyone_can_spend(group: &mut Group) {
    let count = group.phones.len();
    for signers in groups_of(count, group.threshold) {
        for proposer in 0..count {
            group.spend(proposer, &signers);
        }
    }
}

fn replaced(threshold: usize, count: usize, who: usize) {
    let mut group = Group::ready(threshold, count);
    group.spend(0, &(0..threshold).collect::<Vec<_>>());
    let saved = backup(&group.phones[who]);
    let descriptors = group.phones[who].vault.descriptors().unwrap();
    lose(&mut group, who, saved);
    assert_eq!(group.phones[who].stage(), Stage::Linking);
    group.phones[who].restart();
    accept_by_all(&group, who);
    group.deliver();
    group.assert_ready();
    assert_eq!(group.phones[who].vault.descriptors().unwrap(), descriptors);
    everyone_can_spend(&mut group);
    // The new phone can be backed up in turn, and everyone's record names it.
    let again = backup(&group.phones[who]);
    assert_eq!(group.phones[who].vault.check_backup(again.words), Ok(true));
    assert!(group.phones.iter().all(|p| p.vault.wallet_record().unwrap() == again.record));
}

#[test]
fn a_member_of_2_of_2_comes_back() {
    replaced(2, 2, 1);
}

#[test]
fn the_organiser_of_2_of_3_comes_back() {
    replaced(2, 3, 0);
}

#[test]
fn a_member_of_3_of_5_comes_back() {
    replaced(3, 5, 3);
}

#[test]
fn one_member_can_be_away_while_another_comes_back() {
    let mut group = Group::ready(2, 3);
    let saved = backup(&group.phones[2]);
    lose(&mut group, 2, saved);
    group.phones[1].is_online = false;
    accept(&group, 2, 0);
    group.deliver_for_a_while();
    assert_eq!(group.phones[2].stage(), Stage::Ready);
    assert_eq!(group.phones[2].vault.status().unwrap().linked, ["alice"]);
    group.spend(2, &[0, 2]);
    assert!(group.phones[2].vault.propose(group.payment(&[1, 2], 70_000)).is_err());

    group.phones[1].is_online = true;
    group.deliver_for_a_while();
    assert_eq!(group.phones[2].vault.status().unwrap().linked, ["alice"]);
    accept(&group, 2, 1);
    group.deliver();
    everyone_can_spend(&mut group);
}

/// The second backup was made before the first phone was replaced, so it names a phone that's gone.
#[test]
fn two_members_come_back_from_backups_that_dont_know_about_each_other() {
    let mut group = Group::ready(3, 5);
    let (first, second) = (backup(&group.phones[1]), backup(&group.phones[4]));
    lose(&mut group, 1, first);
    accept_by_all(&group, 1);
    group.deliver();
    lose(&mut group, 4, second);
    accept_by_all(&group, 4);
    group.deliver_for_a_while();
    assert_eq!(group.phones[4].vault.status().unwrap().linked, ["alice", "charlie", "dave"]);
    accept(&group, 1, 4);
    group.deliver();
    group.assert_ready();
    everyone_can_spend(&mut group);
}

#[test]
fn a_member_can_come_back_many_times() {
    let mut group = Group::ready(2, 3);
    for _ in 0..7 {
        let saved = backup(&group.phones[1]);
        lose(&mut group, 1, saved);
        accept_by_all(&group, 1);
        group.deliver();
        group.assert_ready();
        group.spend(1, &[1, 2]);
        group.spend(0, &[0, 2]); // nobody else's nonces were pushed out
    }
}

/// Until each owner accepts it, a new phone is a stranger. Afterwards the lost phone is.
#[test]
fn only_the_accepted_phone_is_listened_to() {
    let mut group = Group::ready(2, 3);
    let saved = backup(&group.phones[1]);
    let mut lost = lose(&mut group, 1, saved);
    group.deliver_for_a_while();
    assert_eq!(group.phones[1].stage(), Stage::Linking);
    group.phones[1].is_online = false;
    group.spend(0, &[0, 2]); // and it's no trouble to the others
    group.phones[1].is_online = true;

    accept_by_all(&group, 1);
    group.deliver();
    let id = lost.vault.propose(group.payment(&[0, 1], 70_000)).unwrap();
    let letter = lost.vault.letter_for("alice".into()).unwrap().unwrap().bytes;
    let alice = &group.phones[0].vault;
    assert!(matches!(alice.receive("bob".into(), letter), Err(VaultError::Refused { .. })));
    assert!(alice.proposals().unwrap().iter().all(|p| p.id != id));
    group.assert_ready();

    // It can't be brought back by mistake either.
    let device = lost.vault.status().unwrap().device;
    assert!(matches!(alice.replace_phone("bob".into(), device), Err(VaultError::Invalid { .. })));
    // The lost phone hears that it's no longer in use from nobody, and does no harm.
    let _ =
        group.phones[0].vault.letter_for("bob".into()).unwrap().map(|l| lost.vault.receive("alice".into(), l.bytes));
    lost.restart();
    group.spend(1, &[0, 1]);
}

#[test]
fn open_payments_with_the_lost_phone_end_and_others_go_on() {
    let mut group = Group::ready(2, 3);
    let propose = |group: &Group, by: usize, signers: &[usize]| {
        group.phones[by].vault.propose(group.payment(signers, 70_000)).unwrap()
    };
    let finished = group.payment(&[0, 1], 70_000);
    let finished = group.phones[0].vault.propose(finished).unwrap();
    group.deliver();
    group.phones.iter().take(2).for_each(|p| p.vault.approve(finished.clone()).unwrap());
    group.deliver();
    let with_bob = propose(&group, 0, &[0, 1]);
    let without_bob = propose(&group, 0, &[0, 2]);
    let by_bob = propose(&group, 1, &[0, 2]);
    group.deliver();
    group.phones[0].vault.approve(with_bob.clone()).unwrap();

    let saved = backup(&group.phones[1]);
    lose(&mut group, 1, saved);
    accept_by_all(&group, 1);
    group.deliver();
    for phone in &group.phones {
        let open: Vec<_> = phone.vault.proposals().unwrap().into_iter().map(|p| p.id).collect();
        assert!(!open.contains(&with_bob) && !open.contains(&by_bob), "{}", phone.name);
    }
    // History still knows who signed.
    assert_eq!(group.phones[0].proposal(&finished).signers, ["alice", "bob"]);
    for i in [0, 2] {
        group.phones[i].vault.approve(without_bob.clone()).unwrap();
    }
    group.deliver();
    assert!(group.phones[0].proposal(&without_bob).signed_tx.is_some());
    everyone_can_spend(&mut group);
}

#[test]
fn restarts_and_lost_letters_dont_matter() {
    let mut group = Group::ready(2, 3);
    group.spend(0, &[0, 1]);
    let saved = backup(&group.phones[1]);
    lose(&mut group, 1, saved);
    accept_by_all(&group, 1);
    let mut n = 0;
    for _ in 0..12 {
        group.round(&mut |_, _, bytes| {
            n += 1;
            [vec![], vec![bytes.clone()], vec![bytes.clone(), bytes]][n % 3].clone()
        });
        group.phones.iter_mut().for_each(Phone::restart);
    }
    group.deliver();
    group.assert_ready();
    everyone_can_spend(&mut group);
}

/// The nonces the lost phone was promised are erased, and old copies still never open after signing.
#[test]
fn an_old_copy_from_before_the_replacement_never_opens_after_signing() {
    let mut group = Group::ready(2, 2);
    let old = group.phones[0].copy_files();
    let saved = backup(&group.phones[1]);
    lose(&mut group, 1, saved);
    accept_by_all(&group, 1);
    group.deliver();
    group.spend(0, &[0, 1]);
    group.phones[0].restore_files(&old);
    assert_eq!(group.phones[0].try_open().err(), Some(VaultError::OldCopy));
}

#[test]
fn a_backup_that_doesnt_fit_changes_nothing() {
    let (group, other) = (Group::ready(2, 3), Group::ready(2, 3));
    let good = || backup(&group.phones[1]);
    let new = Phone::new("bob");
    let refuse = |what: &str, change: &dyn Fn(&mut Backup)| {
        let mut b = good();
        change(&mut b);
        assert!(new.vault.restore(b.record, b.words).is_err(), "{what}");
        assert_eq!(new.stage(), Stage::NoPlan, "{what}");
    };
    refuse("another wallet's words", &|b| b.words = other.phones[1].vault.backup_words().unwrap());
    refuse("another wallet's key", &|b| {
        b.record.public_polynomial = other.phones[1].vault.wallet_record().unwrap().public_polynomial
    });
    refuse("words in the wrong place", &|b| b.words.words.swap(3, 4));
    refuse("another member's number", &|b| b.words.share_number = 3);
    refuse("a number nobody has", &|b| b.words.share_number = 9);
    refuse("a cut key", &|b| b.record.public_polynomial.truncate(33));
    refuse("a damaged key", &|b| b.record.public_polynomial[40] ^= 1);
    refuse("an empty key", &|b| b.record.public_polynomial.clear());
    refuse("a different threshold", &|b| b.record.plan.threshold = 3);
    refuse("the same number twice", &|b| b.record.share_numbers = vec![1, 2, 2]);
    refuse("a missing number", &|b| b.record.share_numbers = vec![1, 2]);
    let b = good();
    new.vault.restore(b.record, b.words).unwrap();
    let b = good();
    assert!(new.vault.restore(b.record, b.words).is_err(), "it already has a wallet");
}

/// Two lost phones of a 2 of 3 wallet, or both of a 2 of 2. Nobody is left who could vouch for the wallet.
#[test]
fn enough_members_come_back_when_all_phones_are_lost() {
    for (count, back) in [(2, vec![0, 1]), (3, vec![0, 2])] {
        let mut group = Group::ready(2, count);
        group.spend(0, &[0, 1]);
        let descriptors = group.phones[0].vault.descriptors().unwrap();
        let saved: Vec<_> = group.phones.iter().map(backup).collect();
        for (who, saved) in saved.into_iter().enumerate() {
            lose(&mut group, who, saved);
            group.phones[who].is_online = back.contains(&who);
        }
        // The coins can be found, and a new backup made, before anybody is accepted.
        for who in &back {
            let phone = &group.phones[*who];
            assert_eq!(phone.vault.descriptors().unwrap(), descriptors);
            assert_eq!(phone.vault.check_backup(backup(phone).words), Ok(true));
            assert!(phone.vault.proposals().unwrap().is_empty());
        }
        accept(&group, back[0], back[1]);
        group.deliver_for_a_while();
        assert_eq!(group.phones[back[0]].stage(), Stage::Linking);
        accept(&group, back[1], back[0]);
        group.deliver_for_a_while();
        for proposer in &back {
            let payment = group.payment(&back, 70_000);
            let id = group.phones[*proposer].vault.propose(payment.clone()).unwrap();
            group.deliver_for_a_while();
            back.iter().for_each(|i| group.phones[*i].vault.approve(id.clone()).unwrap());
            group.deliver_for_a_while();
            let signed = group.phones[*proposer].proposal(&id).signed_tx.expect("both approved");
            group.check(&signed, &payment);
        }
    }
}

#[test]
fn only_another_members_phone_can_be_replaced() {
    let group = Group::ready(2, 3);
    let new = Phone::new("new").vault.status().unwrap().device;
    let (alice, carol) = (&group.phones[0].vault, group.phones[2].vault.status().unwrap().device);
    let bob = group.phones[1].vault.status().unwrap().device;
    for (contact, device) in [("alice", &new), ("mallory", &new), ("bob", &carol), ("bob", &bob), ("bob", &"zz".into())]
    {
        assert!(alice.replace_phone(contact.into(), device.clone()).is_err(), "{contact} {device}");
    }
    let fresh = Phone::new("bob").vault;
    assert_eq!(fresh.replace_phone("alice".into(), new.clone()), Err(VaultError::NotReady));
    assert_eq!(fresh.wallet_record(), Err(VaultError::NotReady));
    // A code is only right for one person and one phone.
    let code = |contact: &str, device: &str| alice.phone_code(contact.into(), device.into()).unwrap();
    assert_ne!(code("bob", &new), code("bob", &bob));
    assert_ne!(code("bob", &new), code("charlie", &new));
}

#[test]
fn a_record_survives_being_written_down() {
    let group = Group::ready(3, 5);
    let record = group.phones[2].vault.wallet_record().unwrap();
    assert_eq!(record.share_numbers, [1, 2, 3, 4, 5]);
    assert_eq!(record.public_polynomial.len(), 99);
    assert_eq!(record_from_bytes(record_to_bytes(record.clone())), Ok(record.clone()));
    let mut bytes = record_to_bytes(record);
    bytes.push(0);
    assert!(record_from_bytes(bytes).is_err());
}
