//! Proposing, checking and answering payments.

use super::*;

/// A signing request that passed every check in [`Engine::check_request`].
pub(super) struct Checked {
    pub id: SignSessionId,
    pub template: TransactionTemplate,
    pub signers: Vec<String>,
}

impl Engine {
    pub fn propose(&mut self, payment: Payment) -> Res<String> {
        let (_, access) = self.ready()?;
        let signers = self.signers(&payment)?;
        let template = self.build(&payment)?;
        let task = WireSignTask::BitcoinTransaction(template);
        let access = access.access_structure_ref();
        let id = self.coordinator.start_sign(access, task, &signers, &mut OsRng).map_err(refused)?;
        for device in signers {
            let request = self.coordinator.request_device_sign(id, device, self.app_key());
            self.pass_from_coordinator(request.into_iter().collect())?;
        }
        self.settle()?;
        Ok(id.to_string())
    }

    pub fn quote(&self, payment: &Payment) -> Res<Quote> {
        self.signers(payment)?;
        let template = self.build(payment)?;
        let spent: u64 = payment.coins.iter().map(|c| c.sats).sum();
        let paid: u64 = template.outputs().iter().map(|o| o.txout().value.to_sat()).sum();
        Ok(Quote { fee_sats: spent - paid, change_sats: paid - payment.sats })
    }

    fn signers(&self, payment: &Payment) -> Res<BTreeSet<DeviceId>> {
        let plan = self.plan()?;
        let signers: BTreeSet<_> = payment
            .signers
            .iter()
            .map(|c| plan.device_of(c).ok_or_else(|| invalid("a chosen signer isn't in this wallet")))
            .collect::<Res<_>>()?;
        if signers.len() != plan.threshold as usize {
            return Err(invalid("choose exactly as many signers as the wallet needs"));
        }
        Ok(signers)
    }

    pub(super) fn build(&self, payment: &Payment) -> Res<TransactionTemplate> {
        let n = payment.coins.len();
        if n == 0 || n > NONCE_BATCH_SIZE as usize {
            return Err(invalid("choose between 1 and 30 coins"));
        }
        let to = Address::from_str(&payment.to)
            .map_err(|_| invalid("the address isn't valid"))?
            .require_network(self.plan()?.network.bitcoin())
            .map_err(|_| invalid("the address is for a different network"))?;
        if payment.sats < DUST || payment.fee_rate == 0 {
            return Err(invalid("the amount or fee is too small"));
        }
        let mut template = TransactionTemplate::new();
        let mut total = 0u64;
        for coin in &payment.coins {
            let owner = self.spk(coin.chain, coin.index)?;
            let outpoint = OutPoint {
                txid: coin.txid.parse().map_err(|_| invalid("a coin's transaction id isn't valid"))?,
                vout: coin.vout,
            };
            if template.inputs().iter().any(|i| i.outpoint() == outpoint) {
                return Err(invalid("a coin is listed twice"));
            }
            total = total.checked_add(coin.sats).filter(|t| *t <= MAX_SATS).ok_or_else(|| invalid("too many coins"))?;
            let txout = TxOut { value: Amount::from_sat(coin.sats), script_pubkey: owner.spk() };
            template.push_owned_input(PushInput::spend_outpoint(&txout, outpoint), owner).map_err(refused)?;
        }
        template
            .push_foreign_output(TxOut { value: Amount::from_sat(payment.sats), script_pubkey: to.script_pubkey() });

        let size = |t: &TransactionTemplate| {
            let mut tx = t.to_rust_bitcoin_tx();
            tx.input.iter_mut().for_each(|i| i.witness.push([0u8; 64]));
            tx.vsize() as u64
        };
        let left_after = |vsize: u64| {
            let fee = vsize.checked_mul(payment.fee_rate)?;
            total.checked_sub(payment.sats)?.checked_sub(fee)
        };
        let change = self.spk(Chain::Change, payment.change_index)?;
        let mut with_change = template.clone();
        with_change.push_owned_output(Amount::from_sat(DUST), change.clone());
        match left_after(size(&with_change)) {
            Some(rest) if rest >= DUST => template.push_owned_output(Amount::from_sat(rest), change),
            // Too little left to be worth an output of its own, so it goes to the fee.
            _ => {
                left_after(size(&template)).ok_or(VaultError::NotEnough)?;
            }
        }
        Ok(template)
    }

    /// Decides whether a request is one this app would ever show its owner.
    pub(super) fn check_request(&mut self, from: &str, request: &RequestSign) -> Res<Checked> {
        let (key, access) = self.ready()?;
        let group = &request.group_sign_req;
        if group.access_structure_id != access.access_structure_ref().access_structure_id {
            return Err(refused("it's for a different wallet"));
        }
        let WireSignTask::BitcoinTransaction(template) = &group.sign_task else {
            return Err(refused("it isn't a Bitcoin transaction"));
        };
        // Amounts first: Frostsnap adds them up without checking for overflow.
        let sum = |mut values: Box<dyn Iterator<Item = u64> + '_>| {
            values.try_fold(0u64, |a, v| a.checked_add(v).filter(|t| *t <= MAX_SATS))
        };
        let paid = sum(Box::new(template.outputs().iter().map(|o| o.txout().value.to_sat())));
        let spent = sum(Box::new(template.inputs().iter().map(|i| i.txout().value.to_sat())));
        if paid.zip(spent).is_none_or(|(paid, spent)| paid > spent) {
            return Err(refused("its amounts don't add up"));
        }
        let mine = template.as_seen_by(key);
        let n = mine.inputs().len();
        if n == 0 || n > NONCE_BATCH_SIZE as usize || group.agg_nonces.len() != n || !mine.owns_every_input() {
            return Err(refused("it doesn't spend only this wallet's coins"));
        }
        let coins: BTreeSet<_> = mine.inputs().iter().map(|i| i.outpoint()).collect();
        let tx = mine.to_rust_bitcoin_tx();
        let is_plain = tx.version == bitcoin::transaction::Version::TWO
            && tx.lock_time == bitcoin::absolute::LockTime::ZERO
            && tx.input.iter().all(|i| i.sequence == Sequence::ENABLE_RBF_NO_LOCKTIME);
        if coins.len() != n || !is_plain {
            return Err(refused("it has unusual settings this app doesn't show"));
        }
        let holders = access.device_to_share_indicies();
        let plan = self.plan()?;
        let signers: Vec<_> = plan
            .members
            .iter()
            .filter(|m| {
                holders.get(&plan.device_of(&m.contact).expect("a member")).is_some_and(|i| group.parties.contains(i))
            })
            .map(|m| m.contact.clone())
            .collect();
        if group.parties.len() != signers.len() || signers.len() != plan.threshold as usize {
            return Err(refused("it names the wrong signers"));
        }
        let nonces = request.device_sign_req.nonces;
        if self.db.stream_owner(&nonces.stream_id.0)?.as_deref() != Some(from) {
            return Err(refused("it uses nonces that weren't given to its sender"));
        }
        let at = self.signer.nonce_slots().get(nonces.stream_id).and_then(|s| s.read_slot()).map(|s| s.index);
        if at.is_none_or(|at| nonces.index.saturating_sub(at) > 10_000) || nonces.index > u32::MAX / 2 {
            return Err(refused("it uses nonces that don't exist"));
        }
        Ok(Checked { id: group.session_id(), template: template.clone(), signers })
    }

    /// Makes one saved request answerable again. It's checked each time, and never trusted because
    /// it was saved.
    pub(super) fn load_request(&mut self, from: &str, raw: &[u8]) -> Res<()> {
        let request: RequestSign = decode(raw)?;
        let checked = self.check_request(from, &request)?;
        let message = CoordinatorToDeviceMessage::Signing(CoordinatorSigning::RequestSign(Box::new(request)));
        for send in self.signer.recv_coordinator_message(message, &mut OsRng).map_err(refused)? {
            if let DeviceSend::ToUser(user) = send {
                if let DeviceToUserMessage::SignatureRequest { phase } = *user {
                    if phase.session_id == checked.id {
                        self.requests.insert(checked.id, (from.into(), phase));
                    }
                }
            }
        }
        Ok(())
    }

    pub(super) fn load_requests(&mut self) -> Res<()> {
        for (id, from, raw, answer) in self.db.requests()? {
            if answer == OPEN {
                if let Err(e) = self.load_request(&from, &raw) {
                    self.db.forget_request(&id)?;
                    self.events.push(Event::MessageRefused { contact: from, reason: e.to_string() });
                } else {
                    self.announce(&id, &from)?;
                }
            }
        }
        Ok(())
    }

    pub(super) fn announce(&mut self, id: &[u8], from: &str) -> Res<()> {
        if self.plan()?.device_of(from) != Some(self.me()) {
            self.events.push(Event::ApprovalAsked { id: hex(id), contact: from.into() });
        }
        Ok(())
    }

    pub(super) fn requested(&mut self, from: &str, request: RequestSign) -> Res<()> {
        let id = request.group_sign_req.session_id();
        let raw = encode(&request);
        if self.is_ready()? {
            self.load_request(from, &raw)?;
            self.announce(&id.0, from)?;
        } else if self.db.requests()?.len() >= SLOTS {
            return Err(refused("too many requests before the wallet is ready"));
        }
        // Another member may finish setup first and propose before this phone is ready to look.
        self.db.add_request(&id.0, from, &raw)
    }

    pub fn approve(&mut self, id: &str) -> Res<()> {
        let id = parse_id(id)?;
        let (from, phase) = self.requests.remove(&id).ok_or(VaultError::NoSuchProposal)?;
        let to = self.plan()?.device_of(&from).ok_or(VaultError::NoSuchProposal)?;
        let messages = self.signer.sign_ack(*phase, &mut Prf(&self.secrets.derivation)).map_err(refused)?;
        self.db.answer_request(&id.0, APPROVED)?;
        self.pass_from_signer(to, messages)?;
        self.settle()
    }

    /// A signature that was already given can't be taken back.
    pub fn refuse(&mut self, id: &str) -> Res<()> {
        let id = parse_id(id)?;
        let (from, _) = self.requests.remove(&id).ok_or(VaultError::NoSuchProposal)?;
        if self.plan()?.device_of(&from) == Some(self.me()) {
            return self.cancel(&id.to_string());
        }
        self.db.answer_request(&id.0, REFUSED)?;
        self.db.queue(&from, &encode(&Body::Refused { id: id.0 }))
    }

    /// Withdraws this phone's own proposal.
    pub fn cancel(&mut self, id: &str) -> Res<()> {
        let id = parse_id(id)?;
        let Some(SignSession::Active(session)) = self.coordinator.get_sign_session(id) else {
            return Err(VaultError::NoSuchProposal);
        };
        self.coordinator.cancel_sign_session(id);
        self.requests.remove(&id);
        self.db.forget_request(&id.0)?;
        let devices: Vec<_> = session.init.nonces.keys().copied().collect();
        for device in &devices {
            if let Some(contact) = self.plan()?.contact_of(*device).filter(|_| *device != self.me()) {
                self.db.queue(&contact, &encode(&Body::Cancelled { id: id.0 }))?;
            }
        }
        self.top_up(devices)?;
        self.settle()
    }

    /// Clears a proposal that is over: sent, refused or cancelled.
    pub fn forget(&mut self, id: &str) -> Res<()> {
        let id = parse_id(id)?;
        let is_open = matches!(self.coordinator.get_sign_session(id), Some(SignSession::Active(_)));
        if is_open || self.requests.contains_key(&id) {
            return Err(invalid("answer or cancel this proposal first"));
        }
        self.coordinator.forget_finished_sign_session(id);
        self.db.forget_request(&id.0)
    }

    pub fn proposals(&mut self) -> Res<Vec<Proposal>> {
        if !self.is_ready()? {
            return Ok(vec![]);
        }
        let mut found = vec![];
        let mut answers = BTreeMap::new();
        for (id, from, raw, answer) in self.db.requests()? {
            let id = SignSessionId(id.try_into().map_err(|_| refused("a saved proposal can't be read"))?);
            let answer = match answer {
                APPROVED => Answer::Approved,
                REFUSED => Answer::Refused,
                CANCELLED => Answer::Withdrawn,
                _ => Answer::NotYet,
            };
            if self.plan()?.device_of(&from) == Some(self.me()) {
                answers.insert(id, answer);
                continue;
            }
            let checked = self.check_request(&from, &decode(&raw)?)?;
            found.push(Proposal { my_answer: answer, ..self.describe(&checked, &from)? });
        }
        let ids: Vec<_> = self.coordinator.active_signing_sessions_by_ssid().keys().copied().collect();
        let finished: Vec<_> = self.coordinator.finished_signing_sessions().keys().copied().collect();
        for id in ids.into_iter().chain(finished) {
            let answer = answers.remove(&id).unwrap_or(Answer::NotAsked);
            found.push(Proposal { my_answer: answer, ..self.own_proposal(id)? });
        }
        Ok(found)
    }

    pub(super) fn own_proposal(&self, id: SignSessionId) -> Res<Proposal> {
        let session = self.coordinator.get_sign_session(id).ok_or(VaultError::NoSuchProposal)?;
        let plan = self.plan()?;
        // A finished payment may have been signed by a phone that was replaced since.
        let old_phones = self.db.old_phones()?;
        let contact = |d: DeviceId| {
            let old = || old_phones.iter().find(|(old, _)| *old == d.to_string()).map(|(_, contact)| contact.clone());
            plan.contact_of(d).or_else(old)
        };
        let contacts = |devices: Vec<DeviceId>| devices.into_iter().filter_map(contact).collect::<Vec<_>>();
        let (init, approved, signatures) = match &session {
            SignSession::Active(s) => (&s.init, contacts(s.received_from().collect()), None),
            SignSession::Finished(s) => {
                (&s.init, contacts(s.init.nonces.keys().copied().collect()), Some(&s.signatures))
            }
        };
        let WireSignTask::BitcoinTransaction(template) = &init.group_request.sign_task else {
            return Err(VaultError::NoSuchProposal);
        };
        let mut signers = contacts(init.nonces.keys().copied().collect());
        signers.sort_by_key(|c| plan.members.iter().position(|m| m.contact == *c));
        let checked = Checked { id, template: template.clone(), signers };
        let me = plan.contact_of(self.me()).ok_or(VaultError::NoPlan)?;
        let signed_tx = signatures
            .map(|s| {
                template.as_seen_by(self.ready()?.0).to_signed_rust_bitcoin_tx(s).map_err(|e| refused(format!("{e:?}")))
            })
            .transpose()?;
        if let Some(tx) = &signed_tx {
            self.check_signatures(&checked, tx)?;
        }
        Ok(Proposal {
            approved_by: approved,
            refused_by: self.db.refusals(&id.0)?,
            signed_tx: signed_tx.map(|tx| bitcoin::consensus::encode::serialize_hex(&tx)),
            ..self.describe(&checked, &me)?
        })
    }

    /// Asks libsecp256k1, which Bitcoin Core uses, before anyone gets to broadcast it.
    fn check_signatures(&self, checked: &Checked, tx: &Transaction) -> Res<()> {
        let template = checked.template.as_seen_by(self.ready()?.0);
        let spent: Vec<TxOut> = template.iter_our_inputs().map(|(_, input, _)| input.txout()).collect();
        if spent.len() != tx.input.len() {
            return Err(refused("the payment spends coins that aren't this wallet's"));
        }
        let mut cache = SighashCache::new(tx);
        for (i, input) in tx.input.iter().enumerate() {
            let hash = cache
                .taproot_key_spend_signature_hash(i, &Prevouts::All(&spent), TapSighashType::Default)
                .map_err(refused)?;
            let signature = input.witness.nth(0).ok_or_else(|| refused("a signature is missing"))?;
            let signature = taproot::Signature::from_slice(signature).map_err(refused)?;
            let key = XOnlyPublicKey::from_slice(&spent[i].script_pubkey.as_bytes()[2..]).map_err(refused)?;
            Secp256k1::verification_only()
                .verify_schnorr(&signature.signature, &secp256k1::Message::from_digest(hash.to_byte_array()), &key)
                .map_err(|_| refused("the finished signature isn't valid"))?;
        }
        Ok(())
    }

    /// Everything the owner is shown comes from the bytes that would be signed.
    pub(super) fn describe(&self, checked: &Checked, from: &str) -> Res<Proposal> {
        let (key, _) = self.ready()?;
        let network = self.plan()?.network.bitcoin();
        let tx = checked.template.as_seen_by(key);
        let text = |spk: &ScriptBuf| Address::from_script(spk, network).map(|a| a.to_string()).ok();
        let outputs = tx.outputs().iter().map(|o| {
            let TxOut { value, script_pubkey } = o.txout();
            Output {
                address: text(&script_pubkey),
                script: script_pubkey.to_hex_string(),
                sats: value.to_sat(),
                owner: match o.owner() {
                    SpkOwner::Foreign(_) => OutputOwner::SomeoneElse,
                    SpkOwner::Local(l) => match l.bip32_path.account_keychain.keychain {
                        Keychain::External => OutputOwner::ThisWallet { index: l.bip32_path.index.to_u32() },
                        Keychain::Internal => OutputOwner::Change { index: l.bip32_path.index.to_u32() },
                    },
                },
            }
        });
        let inputs = tx.iter_our_inputs().map(|(_, input, owner)| Coin {
            txid: input.outpoint().txid.to_string(),
            vout: input.outpoint().vout,
            sats: input.txout().value.to_sat(),
            chain: match owner.bip32_path.account_keychain.keychain {
                Keychain::External => Chain::Receive,
                Keychain::Internal => Chain::Change,
            },
            index: owner.bip32_path.index.to_u32(),
        });
        Ok(Proposal {
            id: checked.id.to_string(),
            proposer: from.into(),
            txid: tx.txid().to_string(),
            coins: inputs.collect(),
            outputs: outputs.collect(),
            fee_sats: tx.fee().unwrap_or_default(),
            fee_rate: tx.feerate().unwrap_or_default(),
            signers: checked.signers.clone(),
            approved_by: vec![],
            refused_by: vec![],
            my_answer: Answer::NotYet,
            signed_tx: None,
        })
    }
}

pub(super) const OPEN: i64 = 0;
pub(super) const APPROVED: i64 = 1;
pub(super) const REFUSED: i64 = 2;
pub(super) const CANCELLED: i64 = 3;

pub(super) fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

pub(super) fn parse_id(id: &str) -> Res<SignSessionId> {
    id.parse().map_err(|_| VaultError::NoSuchProposal)
}
