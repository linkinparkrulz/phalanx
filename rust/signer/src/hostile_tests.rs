//! A member whose app was changed to send what this one never would.

#[path = "../tests/common/mod.rs"]
mod common;

use crate::engine::Engine;
use crate::wire::{decode, encode, Body};
use crate::*;
use bitcoin::{Amount, OutPoint, ScriptBuf, TxOut};
use common::*;
use frostsnap_core::bitcoin_transaction::{LocalSpk, PushInput, TransactionTemplate};
use frostsnap_core::message::signing::{CoordinatorSigning, OpenNonceStreams};
use frostsnap_core::message::{CoordinatorToDeviceMessage as ToSigner, Keygen, RequestSign};
use frostsnap_core::nonce_stream::{CoordNonceStreamState, NonceStreamId};
use frostsnap_core::tweak::{BitcoinBip32Path, NormalIndex};
use frostsnap_core::WireSignTask;

/// Changes what `from` is about to send to `to`.
fn tamper(group: &Group, from: usize, to: usize, change: impl Fn(Body) -> Body) {
    let contact = &group.phones[to].name;
    for (seq, body) in engine(&group.phones[from], |e| e.db.unacknowledged(contact).unwrap()) {
        let body = encode(&change(decode(&body).unwrap()));
        engine(&group.phones[from], |e| e.db.replace_unsent(contact, seq, &body).unwrap());
    }
}

fn send(group: &Group, from: usize, to: usize, message: ToSigner) {
    let contact = &group.phones[to].name;
    group.phones[from].vault.act(|e| e.db.queue(contact, &encode(&Body::ToSigner(Box::new(message))))).unwrap();
}

fn engine<T>(phone: &Phone, look: impl FnOnce(&mut Engine) -> T) -> T {
    phone.vault.act(|e| Ok(look(e))).unwrap()
}

fn was_refused(phone: &Phone) -> bool {
    phone.events.iter().any(|e| matches!(e, Event::MessageRefused { .. }))
}

/// Alice's app alters an honest request before sending it. Bob's phone must not offer to sign it.
fn altered_request_is_refused(what: &str, alter: impl Fn(&Group, &mut RequestSign)) {
    let mut group = Group::ready(2, 3);
    group.phones[0].vault.propose(group.payment(&[0, 1], 70_000)).unwrap();
    tamper(&group, 0, 1, |body| {
        let Body::ToSigner(message) = body else { panic!("only the request is waiting") };
        let ToSigner::Signing(CoordinatorSigning::RequestSign(mut request)) = *message else { panic!() };
        alter(&group, &mut request);
        Body::ToSigner(Box::new(ToSigner::Signing(CoordinatorSigning::RequestSign(request))))
    });
    group.deliver();
    assert!(was_refused(&group.phones[1]), "{what}: {:?}", group.phones[1].events);
    assert!(group.phones[1].vault.proposals().unwrap().is_empty(), "{what}");
    group.spend(2, &[1, 2]); // and nothing is stuck
}

fn template(request: &mut RequestSign) -> &mut TransactionTemplate {
    match &mut request.group_sign_req.sign_task {
        WireSignTask::BitcoinTransaction(t) => t,
        _ => panic!("payments are Bitcoin transactions"),
    }
}

fn own(group: &Group, index: u32) -> LocalSpk {
    engine(&group.phones[0], |e| LocalSpk {
        master_appkey: e.master_appkey(),
        bip32_path: BitcoinBip32Path::external(NormalIndex::new(index).unwrap()),
    })
}

#[test]
fn text_isnt_signed() {
    altered_request_is_refused("a text message", |_, r| {
        r.group_sign_req.sign_task = WireSignTask::Test { message: "hello".into() };
    });
}

#[test]
fn hidden_timelocks_arent_signed() {
    altered_request_is_refused("a lock time", |_, r| {
        template(r).set_lock_time(bitcoin::absolute::LockTime::from_consensus(500_000));
    });
}

#[test]
fn someone_elses_coins_arent_signed_along() {
    altered_request_is_refused("a foreign coin", |_, r| {
        let txout = TxOut { value: Amount::from_sat(1_000), script_pubkey: ScriptBuf::new() };
        template(r).push_foreign_input(PushInput::spend_outpoint(&txout, OutPoint::null()));
    });
}

#[test]
fn impossible_amounts_arent_signed() {
    altered_request_is_refused("more out than in", |_, r| {
        template(r).push_foreign_output(TxOut { value: Amount::from_sat(1 << 40), script_pubkey: ScriptBuf::new() });
    });
    altered_request_is_refused("amounts that overflow", |g, r| {
        for _ in 0..2 {
            template(r).push_owned_output(Amount::from_sat(u64::MAX / 2 + 1), own(g, 1));
        }
    });
}

#[test]
fn wrong_nonces_arent_used() {
    altered_request_is_refused("too few group nonces", |_, r| {
        r.group_sign_req.agg_nonces.pop();
    });
    altered_request_is_refused("an unknown nonce stream", |_, r| {
        r.device_sign_req.nonces.stream_id = NonceStreamId([7; 16]);
    });
    altered_request_is_refused("nonces far ahead", |_, r| r.device_sign_req.nonces.index = u32::MAX - 1);
    altered_request_is_refused("another member's nonces", |g, r| {
        r.device_sign_req.nonces.stream_id = engine(&g.phones[1], |e| e.a_stream_of("charlie"));
    });
}

#[test]
fn signers_must_match_the_threshold() {
    altered_request_is_refused("one signer", |_, r| {
        r.group_sign_req.parties.pop_last();
    });
}

/// The signer itself refuses to use a nonce twice, even if the request looks new.
#[test]
fn a_used_nonce_isnt_used_again() {
    let mut group = Group::ready(2, 2);
    group.phones[0].vault.propose(group.payment(&[0, 1], 70_000)).unwrap();
    let first = std::cell::RefCell::new(None);
    tamper(&group, 0, 1, |body| {
        if let Body::ToSigner(m) = &body {
            if let ToSigner::Signing(CoordinatorSigning::RequestSign(r)) = &**m {
                *first.borrow_mut() = Some(r.device_sign_req.nonces);
            }
        }
        body
    });
    group.deliver();
    let id = group.phones[1].vault.proposals().unwrap()[0].id.clone();
    group.phones[1].vault.approve(id).unwrap();
    group.deliver();

    group.phones[0].vault.propose(group.payment(&[0, 1], 60_000)).unwrap();
    tamper(&group, 0, 1, |body| match body {
        Body::ToSigner(mut m) => {
            if let ToSigner::Signing(CoordinatorSigning::RequestSign(r)) = &mut *m {
                r.device_sign_req.nonces = first.borrow().unwrap();
            }
            Body::ToSigner(m)
        }
        other => other,
    });
    group.deliver();
    let bob = &group.phones[1].vault;
    let before = bob.status().unwrap().generation;
    let again = bob.proposals().unwrap().into_iter().find(|p| p.my_answer == Answer::NotYet).unwrap();
    assert!(matches!(bob.approve(again.id), Err(VaultError::Refused { reason }) if reason.contains("reuse nonces")));
    assert_eq!(bob.status().unwrap().generation, before);
}

#[test]
fn another_member_cant_ask_for_backup_words() {
    let mut group = Group::ready(2, 2);
    // Exactly what alice's phone would tell its own signer, but aimed at bob's share.
    let message = engine(&group.phones[0], |e| e.ask_backup_of("bob"));
    send(&group, 0, 1, message);
    group.deliver();
    assert!(was_refused(&group.phones[1]));
}

#[test]
fn a_member_cant_push_out_others_nonces() {
    let mut group = Group::ready(2, 3);
    let streams = (0..20u8)
        .map(|i| CoordNonceStreamState { stream_id: NonceStreamId([i; 16]), index: 0, remaining: 0 })
        .collect();
    send(&group, 0, 1, ToSigner::Signing(CoordinatorSigning::OpenNonceStreams(OpenNonceStreams { streams })));
    group.deliver();
    assert!(was_refused(&group.phones[1]));
    group.spend(2, &[1, 2]);
    group.spend(0, &[0, 1]);
}

#[test]
fn an_organiser_cant_start_a_different_setup() {
    let mut group = Group::new(3);
    let plan = group.plan(2, false);
    group.join(&plan);
    tamper(&group, 0, 1, |body| match body {
        Body::ToSigner(mut m) => {
            if let ToSigner::KeyGen(Keygen::Begin(begin)) = &mut *m {
                begin.threshold = 1;
            }
            Body::ToSigner(m)
        }
        other => other,
    });
    group.deliver();
    assert!(matches!(group.phones[1].stage(), Stage::Failed { .. }), "{:?}", group.phones[1].stage());
}

#[test]
fn a_message_that_crashes_the_code_is_only_tried_once() {
    let mut group = Group::ready(2, 2);
    let bob = &group.phones[1].vault;
    let next = engine(&group.phones[1], |e| e.db.seen("alice").unwrap()) + 1;
    let hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(|_| {}));
    let result: Result<(), _> = bob.guard(Some(("alice", next)), |e| {
        e.db.begin()?;
        panic!("as a bug in a library would");
    });
    std::panic::set_hook(hook);
    assert_eq!(result, Err(VaultError::Closed));
    assert_eq!(bob.status().err(), Some(VaultError::Closed));
    group.phones[1].restart();
    assert_eq!(engine(&group.phones[1], |e| e.db.seen("alice").unwrap()), next);
}

/// A restored wallet may hold coins, so another member can't declare it failed.
#[test]
fn nobody_can_end_a_restored_wallet_before_its_ready() {
    let mut group = Group::ready(2, 3);
    let bob = &group.phones[1].vault;
    let (record, words) = (bob.wallet_record().unwrap(), bob.backup_words().unwrap());
    group.phones[1] = Phone::new("bob");
    group.phones[1].vault.restore(record, words).unwrap();
    let device = group.phones[1].vault.status().unwrap().device;
    for i in [0, 2] {
        let vault = &group.phones[i].vault;
        vault.replace_phone("bob".into(), device.clone()).unwrap();
        vault.act(|e| e.db.queue("bob", &encode(&Body::Abort))).unwrap();
        vault.act(|e| e.db.queue("bob", &encode(&Body::Vouch { plan: [1; 32], session: [2; 32] }))).unwrap();
    }
    group.deliver();
    group.assert_ready();
    group.spend(1, &[1, 2]);
}
