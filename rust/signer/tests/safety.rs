//! Crashes, old copies of the files, unreliable delivery and dishonest members.

mod common;
use common::*;
use phalanx_signer::*;
use std::sync::atomic::Ordering;

fn copy_all(group: &Group) -> Vec<tempfile::TempDir> {
    group.phones.iter().map(Phone::copy_files).collect()
}

/// The failure found in the feasibility study: with every phone put back to an old copy, the
/// group signed a different payment with nonces it had already used.
#[test]
fn an_old_copy_never_opens_after_signing() {
    let mut group = Group::ready(2, 3);
    let old = copy_all(&group);
    group.spend(0, &[0, 1]);
    for (phone, files) in group.phones.iter().zip(&old).take(2) {
        phone.restore_files(files);
        assert_eq!(phone.try_open().err(), Some(VaultError::OldCopy), "{}", phone.name);
    }
}

#[test]
fn an_old_copy_taken_while_a_request_was_open_never_opens_after_signing() {
    let mut group = Group::ready(2, 2);
    let id = group.phones[0].vault.propose(group.payment(&[0, 1], 70_000)).unwrap();
    group.deliver();
    let old = group.phones[1].copy_files();
    group.phones[1].vault.approve(id).unwrap();
    group.phones[1].restore_files(&old);
    assert_eq!(group.phones[1].try_open().err(), Some(VaultError::OldCopy));
}

/// As if only the database was restored, and the current seal was left in place.
#[test]
fn an_old_database_with_the_current_seal_never_opens() {
    let mut group = Group::ready(2, 2);
    let phone = &group.phones[1];
    phone.vault.lock();
    let database = phone.folder.path().join("vault.db");
    let old = std::fs::read(&database).unwrap();
    group.phones[1].restart();
    group.spend(0, &[0, 1]);
    group.phones[1].vault.lock();
    std::fs::write(&database, old).unwrap();
    assert_eq!(group.phones[1].try_open().err(), Some(VaultError::OldCopy));
}

/// Nothing was signed since the copy, so no nonce can repeat.
#[test]
fn a_copy_from_before_no_signing_is_harmless() {
    let mut group = Group::ready(2, 2);
    group.phones[1].vault.lock();
    let copy = group.phones[1].copy_files();
    group.phones[1].restore_files(&copy);
    group.phones[1].vault = group.phones[1].try_open().unwrap();
    group.spend(0, &[0, 1]);
}

#[test]
fn files_from_another_phone_dont_open() {
    let group = Group::ready(2, 2);
    let stolen = group.phones[0].copy_files();
    let thief = Phone::new("mallory");
    thief.restore_files(&stolen);
    assert_eq!(thief.try_open().err(), Some(VaultError::OldCopy));
}

/// The key store fails after the signature is saved and before the old key is destroyed. The
/// signature must not come out until that is finished.
#[test]
fn a_signature_waits_until_older_copies_are_useless() {
    let mut group = Group::ready(2, 2);
    let payment = group.payment(&[0, 1], 70_000);
    let id = group.phones[0].vault.propose(payment.clone()).unwrap();
    group.deliver();
    group.phones[0].vault.approve(id.clone()).unwrap();
    let old = group.phones[1].copy_files();

    let bob = &mut group.phones[1];
    bob.hardware.broken.store(1, Ordering::SeqCst);
    assert!(matches!(bob.vault.approve(id.clone()), Err(VaultError::Storage { .. })));
    assert_eq!(bob.vault.letter_for("alice".into()), Err(VaultError::Closed));
    assert_eq!(bob.vault.status().err(), Some(VaultError::Closed));

    // Still broken: it stays shut rather than handing the signature over.
    bob.hardware.broken.store(1, Ordering::SeqCst);
    assert!(matches!(bob.try_open().err(), Some(VaultError::Storage { .. })));

    // Working again: the same signature is delivered, and only now is the older copy dead.
    bob.vault = bob.try_open().unwrap();
    assert_eq!(bob.proposal(&id).my_answer, Answer::Approved);
    group.deliver();
    let signed = group.phones[0].proposal(&id).signed_tx.unwrap();
    group.check(&signed, &payment);
    group.phones[1].restore_files(&old);
    assert_eq!(group.phones[1].try_open().err(), Some(VaultError::OldCopy));
}

#[test]
fn every_restart_during_a_spend_is_survived() {
    let mut group = Group::ready(2, 3);
    for signers in [[0, 1], [1, 2]] {
        let payment = group.payment(&signers, 70_000);
        let [a, b] = signers;
        let id = group.phones[a].vault.propose(payment.clone()).unwrap();
        group.phones[a].restart(); // before the request was sent
        group.deliver();
        group.phones[b].restart(); // before answering it
        group.phones[a].restart();
        group.phones[b].vault.approve(id.clone()).unwrap();
        group.phones[b].restart(); // before the signature was sent
        group.phones[a].vault.approve(id.clone()).unwrap();
        group.phones[a].restart();
        group.deliver();
        group.phones[a].restart(); // before the payment was broadcast
        let signed = group.phones[a].proposal(&id).signed_tx.unwrap();
        group.check(&signed, &payment);
    }
}

#[test]
fn restarting_while_phones_link_up_is_survived() {
    let mut group = Group::new(3);
    let plan = group.plan(2, false);
    group.join(&plan);
    group.deliver();
    group.confirm();
    let mut relay = |_: &str, _: &str, bytes| vec![bytes];
    // After two rounds every phone has saved its share. From then on, restart all of them each round.
    group.round(&mut relay);
    group.round(&mut relay);
    assert!(group.phones.iter().all(|p| p.stage() == Stage::Linking));
    for _ in 0..20 {
        group.round(&mut relay);
        group.phones.iter_mut().for_each(Phone::restart);
    }
    group.assert_ready();
    group.spend(2, &[1, 2]);
}

#[test]
fn a_restart_while_keys_are_made_ends_the_setup_for_everyone() {
    for who in 0..3 {
        let mut group = Group::new(3);
        let plan = group.plan(2, false);
        group.join(&plan);
        group.deliver();
        assert!(matches!(group.phones[who].stage(), Stage::CompareCode { .. }));
        group.phones[who].restart();
        group.deliver();
        for phone in &group.phones {
            assert!(matches!(phone.stage(), Stage::Failed { .. }), "{}: {:?}", phone.name, phone.stage());
            assert!(phone.vault.address(Chain::Receive, 0).is_err());
        }
    }
}

#[test]
fn lost_repeated_and_old_letters_change_nothing() {
    let mut group = Group::new(3);
    let plan = group.plan(2, false);
    group.join(&plan);
    let mut n = 0;
    let mut kept = vec![];
    let mut relay = |from: &str, to: &str, bytes: Vec<u8>| {
        n += 1;
        kept.push((from.to_string(), to.to_string(), bytes.clone()));
        match n % 4 {
            0 => vec![],
            1 => vec![bytes.clone(), bytes],
            _ => vec![bytes],
        }
    };
    group.deliver_with(&mut relay);
    group.confirm();
    group.deliver_with(&mut relay);
    group.assert_ready();
    let payment = group.payment(&[0, 1], 70_000);
    let id = group.phones[0].vault.propose(payment.clone()).unwrap();
    group.deliver_with(&mut relay);
    group.phones[1].vault.approve(id.clone()).unwrap();
    group.phones[0].vault.approve(id.clone()).unwrap();
    group.deliver_with(&mut relay);
    let signed = group.phones[0].proposal(&id).signed_tx.unwrap();
    group.check(&signed, &payment);

    // A relay sends everything it ever saw once more.
    group.phones.iter_mut().for_each(|p| p.events.clear());
    let before: Vec<_> = group.phones.iter().map(|p| p.vault.proposals().unwrap()).collect();
    for (from, to, bytes) in kept {
        let to = group.phones.iter().find(|p| p.name == to).unwrap();
        to.vault.receive(from, bytes).unwrap();
    }
    group.deliver();
    assert!(group.phones.iter().all(|p| p.events.is_empty()));
    assert_eq!(before, group.phones.iter().map(|p| p.vault.proposals().unwrap()).collect::<Vec<_>>());
    group.spend(0, &[0, 2]);
}

/// The organiser tells each member that the other's key is one the organiser controls.
#[test]
fn an_organiser_cant_swap_in_its_own_key() {
    let mut group = Group::new(3);
    let honest = group.plan(2, false);
    let fake = Phone::new("charlie"); // mallory's phone, using charlie's name
    let mut swapped = honest.clone();
    swapped.members[2] = fake.member();
    group.phones[0].vault.join(swapped.clone()).unwrap();
    group.phones[1].vault.join(swapped).unwrap();
    group.phones[2].vault.join(honest).unwrap();
    // Charlie and Bob never accept each other's letters, so this wouldn't go quiet by itself.
    for _ in 0..10 {
        group.round(&mut |_, _, bytes| vec![bytes]);
    }
    assert!(matches!(group.phones[1].stage(), Stage::Failed { .. }), "{:?}", group.phones[1].stage());
    assert!(matches!(group.phones[2].stage(), Stage::Failed { .. }), "{:?}", group.phones[2].stage());
}

#[test]
fn members_must_have_been_sent_the_same_plan() {
    let mut group = Group::new(3);
    let plan = group.plan(2, false);
    group.phones[0].vault.join(plan.clone()).unwrap();
    group.phones[1].vault.join(plan.clone()).unwrap();
    group.phones[2].vault.join(Plan { name: "Something else".into(), ..plan }).unwrap();
    group.deliver();
    for phone in &group.phones {
        assert!(matches!(phone.stage(), Stage::Failed { .. }), "{}: {:?}", phone.name, phone.stage());
    }
}

#[test]
fn letters_only_count_from_their_real_sender_and_wallet() {
    let mut group = Group::ready(2, 3);
    let id = group.phones[0].vault.propose(group.payment(&[0, 1], 70_000)).unwrap();
    let letter = group.phones[0].vault.letter_for("bob".into()).unwrap().unwrap().bytes;
    let bob = &group.phones[1].vault;
    let is_refused = |r: Result<(), VaultError>| matches!(r, Err(VaultError::Refused { .. }));
    assert!(is_refused(bob.receive("charlie".into(), letter.clone())));
    assert!(is_refused(bob.receive("mallory".into(), letter.clone())));
    assert!(is_refused(bob.receive("alice".into(), letter[..letter.len() - 1].to_vec())));
    assert!(is_refused(bob.receive("alice".into(), vec![0xff; 64])));
    let other = Group::ready(2, 2);
    assert!(is_refused(other.phones[1].vault.receive("alice".into(), letter.clone())));
    assert_eq!(group.phones[1].stage(), Stage::Ready);
    bob.receive("alice".into(), letter).unwrap();
    assert_eq!(group.phones[1].proposal(&id).my_answer, Answer::NotYet);
    group.deliver();
}

#[test]
fn only_the_planned_wallet_sizes_are_allowed() {
    let group = Group::new(5);
    let members = |n: usize| group.phones[..n].iter().map(Phone::member).collect::<Vec<_>>();
    let plan = |t, n| new_plan(Network::Testnet4, "Shared".into(), t, members(n), false);
    for (t, n) in [(2, 2), (2, 3), (3, 5)] {
        let made = plan(t, n).unwrap();
        assert_eq!(plan_from_bytes(plan_to_bytes(made.clone())), Ok(made));
    }
    for (t, n) in [(0, 2), (1, 2), (1, 1), (3, 3), (2, 5), (4, 5), (6, 5)] {
        assert!(plan(t, n).is_err(), "{t} of {n}");
    }
    let twice = vec![group.phones[0].member(); 2];
    assert!(new_plan(Network::Testnet4, "Shared".into(), 2, twice, false).is_err());
}

#[test]
fn saved_files_are_encrypted_and_locked() {
    let group = Group::ready(2, 2);
    let phone = &group.phones[0];
    assert_eq!(phone.try_open().err(), Some(VaultError::InUse));
    let bytes = std::fs::read(phone.folder.path().join("vault.db")).unwrap();
    assert!(bytes.len() > 4096);
    // Not "bob": three letters turn up by chance in one of 160 encrypted files of this size.
    for plain in [&b"SQLite format"[..], b"CREATE TABLE peers", b"Shared", b"signer_log", b"alice"] {
        assert!(!bytes.windows(plain.len()).any(|w| w == plain), "found {}", String::from_utf8_lossy(plain));
    }
    let folder = phone.folder.path().to_str().unwrap().to_string();
    phone.vault.lock();
    let again = Vault::create(folder, keeper(phone.folder.path(), &phone.hardware));
    assert_eq!(again.err(), Some(VaultError::AlreadyExists));
    assert!(phone.try_open().is_ok(), "trying to create over a wallet leaves it intact");
}

#[test]
fn an_empty_folder_holds_no_wallet() {
    let folder = tempfile::tempdir().unwrap();
    let opened = Vault::open(folder.path().to_str().unwrap().into(), keeper(folder.path(), &Default::default()));
    assert_eq!(opened.err(), Some(VaultError::NotFound));
}
