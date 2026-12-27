//! Messages between members, and between this phone's own two roles.

use super::*;

/// Numbered in the order they were sent.
type Items = Vec<(u64, Vec<u8>)>;

impl Engine {
    pub fn letter_for(&mut self, contact: &str) -> Res<Option<OutgoingLetter>> {
        let plan = self.plan()?.clone();
        let to = plan.device_of(contact).filter(|d| *d != self.me()).ok_or_else(|| invalid("not another member"))?;
        let items = self.db.unacknowledged(contact)?;
        let needs_reply = !items.is_empty();
        if !self.owes_ack.remove(contact) && !needs_reply {
            return Ok(None);
        }
        let letter = Letter::new(&plan, self.me(), to, self.db.seen(contact)?, items);
        Ok(Some(OutgoingLetter { bytes: encode(&letter), needs_reply }))
    }

    /// Checks the envelope and returns the items not seen before, in order.
    pub fn open_letter(&mut self, contact: &str, bytes: &[u8]) -> Res<(DeviceId, Items)> {
        let plan = self.plan()?.clone();
        let letter = Letter::open(bytes)?;
        if letter.setup_id[..] != plan.setup_id[..] {
            return Err(refused("the message is for a different wallet"));
        }
        if letter.network != plan.network {
            return Err(refused("the message is for a different network"));
        }
        let expected = plan.device_of(contact).ok_or_else(|| refused("the sender isn't in this wallet"))?;
        if expected == self.me() || letter.to != self.me() {
            // The sender was given another key for this phone, which is what a swapped plan looks like.
            self.fail(&format!("{contact} has a different key for this phone. Someone may be interfering."))?;
            return Err(refused("the message is for a different key"));
        }
        if letter.from != expected {
            self.fail(&format!("{contact}'s key isn't the one in the plan. Someone may be interfering."))?;
            return Err(refused("the sender's key doesn't match the plan"));
        }
        self.db.acknowledged(contact, letter.ack)?;
        if !letter.items.is_empty() {
            self.owes_ack.insert(contact.into());
        }
        let mut next = self.db.seen(contact)? + 1;
        let mut new = vec![];
        for (seq, body) in letter.items {
            if seq == next {
                new.push((seq, body));
                next += 1;
            }
        }
        Ok((expected, new))
    }

    /// Handles one new item. A bad one is dropped and reported, so it can't block those after it.
    pub fn take_item(&mut self, contact: &str, from: DeviceId, seq: u64, body: &[u8]) -> Res<()> {
        let device = self.plan()?.device_of(contact).ok_or(VaultError::NoPlan)?;
        if device != from || seq != self.db.seen(contact)? + 1 {
            return Ok(()); // the phone was just replaced, or the same letter arrived twice at once
        }
        self.db.set_seen(contact, seq)?;
        if self.failure()?.is_some() {
            return Ok(());
        }
        match decode(body).and_then(|b| self.handle(contact, device, b)).and_then(|()| self.settle()) {
            Err(VaultError::Refused { reason }) => {
                self.local.clear();
                self.events.push(Event::MessageRefused { contact: contact.into(), reason });
                Ok(())
            }
            other => other,
        }
    }

    /// Runs this phone's own two roles against each other until neither has more to say.
    pub(super) fn settle(&mut self) -> Res<()> {
        loop {
            while let Some(body) = self.local.pop_front() {
                let me = self.me();
                let contact = self.plan()?.contact_of(me).ok_or(VaultError::NoPlan)?;
                self.handle(&contact, me, body)?;
            }
            if !self.advance()? && self.local.is_empty() {
                return Ok(());
            }
        }
    }

    pub(super) fn send(&mut self, to: DeviceId, body: Body) -> Res<()> {
        if to == self.me() {
            self.local.push_back(body);
            return Ok(());
        }
        let contact = self.plan()?.contact_of(to).ok_or_else(|| refused("a message is for a stranger"))?;
        self.db.queue(&contact, &encode(&body))
    }

    pub(super) fn handle(&mut self, contact: &str, from: DeviceId, body: Body) -> Res<()> {
        match body {
            Body::ToSigner(message) => {
                if let Some(message) = self.allow(contact, from, *message)? {
                    let out = self.signer.recv_coordinator_message(message, &mut OsRng).map_err(refused)?;
                    self.pass_from_signer(from, out)?;
                }
                Ok(())
            }
            Body::ToCoordinator(message) => {
                let out = self.coordinator.recv_device_message(from, *message).map_err(refused)?;
                self.pass_from_coordinator(out)
            }
            Body::Vouch { plan, session } => self.vouched(contact, plan, session),
            Body::Joined => self.db.add_joined(contact),
            Body::Abort => {
                self.fail(&format!("{contact} couldn't finish the setup. Start again with a new invitation."))
            }
            Body::Refused { id } => {
                let session = self.coordinator.get_sign_session(SignSessionId(id));
                if matches!(session, Some(SignSession::Active(s)) if s.init.nonces.contains_key(&from)) {
                    self.db.add_refusal(&id, contact)?;
                    self.events.push(Event::Refused { id: hex(&id), contact: contact.into() });
                }
                Ok(())
            }
            Body::Cancelled { id } => {
                let theirs = self.db.requests()?.into_iter().find(|(i, c, ..)| *i == id && c == contact);
                if let Some((_, _, _, answer)) = theirs {
                    self.requests.remove(&SignSessionId(id));
                    if answer == OPEN {
                        self.db.answer_request(&id, CANCELLED)?;
                    }
                    self.events.push(Event::Withdrawn { id: hex(&id), contact: contact.into() });
                }
                Ok(())
            }
        }
    }

    /// What another member's coordinator may ask of this phone's signer. Returns the message if the
    /// signer should see it now.
    pub(super) fn allow(
        &mut self,
        contact: &str,
        from: DeviceId,
        message: CoordinatorToDeviceMessage,
    ) -> Res<Option<CoordinatorToDeviceMessage>> {
        use CoordinatorToDeviceMessage as M;
        let plan = self.plan()?.clone();
        let is_mine = from == self.me();
        let sets_up = plan.devices()[0] == from && self.share().is_none();
        match &message {
            M::KeyGen(keygen) if sets_up && !plan.is_recovery => {
                if let Keygen::Begin(b) = keygen {
                    let matches_plan = b.devices == plan.devices()
                        && b.threshold == plan.threshold
                        && b.key_name == plan.name
                        && b.purpose == self.purpose()?
                        && b.coordinator_public_keys.len() == 1;
                    if !matches_plan || self.db.has("keygen_seen")? {
                        self.fail("The organiser started a different setup from the one agreed.")?;
                        return Ok(None);
                    }
                    self.db.set("keygen_seen", b"")?;
                    self.db.set("keygen_begun", b"")?;
                }
            }
            M::Signing(CoordinatorSigning::OpenNonceStreams(open)) => {
                for stream in &open.streams {
                    match self.db.stream_owner(&stream.stream_id.0)? {
                        Some(owner) if owner == contact => {}
                        None if self.db.stream_count(contact)? < STREAMS => {
                            self.db.add_stream(&stream.stream_id.0, contact)?;
                        }
                        _ => return Err(refused("it asks for too many nonces")),
                    }
                    if stream.index > u32::MAX / 2 {
                        return Err(refused("it asks for nonces that don't exist"));
                    }
                }
            }
            M::Signing(CoordinatorSigning::RequestSign(_)) => {
                let M::Signing(CoordinatorSigning::RequestSign(request)) = message else { unreachable!() };
                self.requested(contact, *request)?;
                return Ok(None);
            }
            M::Restoration(RestoreRequest::RequestHeldShares) => {}
            M::Restoration(RestoreRequest::DisplayBackup { .. }) if is_mine => {}
            M::Restoration(
                RestoreRequest::EnterPhysicalBackup { .. }
                | RestoreRequest::SavePhysicalBackup2(_)
                | RestoreRequest::Consolidate(_),
            ) if sets_up && plan.is_recovery => {}
            _ => return Err(refused("it asks for something this app doesn't do")),
        }
        Ok(Some(message))
    }

    pub(super) fn pass_from_signer(&mut self, coordinator: DeviceId, messages: Vec<DeviceSend>) -> Res<()> {
        for message in messages {
            match message {
                DeviceSend::ToCoordinator(m) => self.send(coordinator, Body::ToCoordinator(m))?,
                DeviceSend::ToUser(m) => self.signer_says(coordinator, *m)?,
            }
        }
        Ok(())
    }

    pub(super) fn signer_says(&mut self, coordinator: DeviceId, message: DeviceToUserMessage) -> Res<()> {
        match message {
            DeviceToUserMessage::CheckKeyGen { phase } => {
                let session = phase.session_hash().0;
                (self.session, self.check) = (Some(session), Some(phase));
                let plan = self.plan()?.hash();
                for contact in self.others()? {
                    self.db.queue(&contact, &encode(&Body::Vouch { plan, session }))?;
                }
                self.compare_vouches()?;
            }
            DeviceToUserMessage::NonceJobs(mut jobs) => {
                jobs.run_until_finished(&mut Prf(&self.secrets.derivation));
                let nonces = DeviceSigning::NonceResponse { segments: jobs.into_segments() };
                self.send(coordinator, Body::ToCoordinator(Box::new(nonces.into())))?;
            }
            DeviceToUserMessage::Restoration(r) => match *r {
                SignerRestoration::DisplayBackup { phase, .. } => {
                    self.shown = Some(phase.decrypt_to_backup(&mut Prf(&self.secrets.derivation)).map_err(refused)?);
                }
                SignerRestoration::EnterBackup { phase } => {
                    self.db.set("enter_id", &encode(&phase.enter_physical_id))?;
                    self.enter = Some(phase);
                    self.use_words(true)?;
                }
                SignerRestoration::ConsolidateBackup(phase) => {
                    let share = &phase.complete_share;
                    let plan = self.plan()?;
                    if share.threshold != plan.threshold || share.purpose != self.purpose()? {
                        return self.fail("These words belong to a wallet with different settings.");
                    }
                    let prf = &mut Prf(&self.secrets.derivation);
                    let out: Vec<_> = self.signer.finish_consolidation(prf, phase, &mut OsRng).into_iter().collect();
                    self.db.clear("words")?;
                    self.db.set("backup_checked", b"")?;
                    self.pass_from_signer(coordinator, out)?;
                }
                _ => {}
            },
            _ => {}
        }
        Ok(())
    }

    pub(super) fn pass_from_coordinator(&mut self, messages: Vec<CoordinatorSend>) -> Res<()> {
        for message in messages {
            match message {
                CoordinatorSend::ToDevice { message, destinations } => {
                    for device in destinations {
                        self.send(device, Body::ToSigner(Box::new(message.clone())))?;
                    }
                }
                CoordinatorSend::ToUser(m) => self.coordinator_says(m)?,
            }
        }
        Ok(())
    }

    pub(super) fn coordinator_says(&mut self, message: CoordinatorToUserMessage) -> Res<()> {
        let key = self.app_key();
        match message {
            CoordinatorToUserMessage::KeyGen {
                keygen_id,
                inner: CoordinatorToUserKeyGenMessage::KeyGenAck { all_acks_received: true, .. },
            } => {
                let done = self.coordinator.finalize_keygen(keygen_id, key, &mut OsRng).map_err(refused)?;
                self.pass_from_coordinator(done.into_iter().collect())?;
            }
            CoordinatorToUserMessage::Signing(CoordinatorToUserSigningMessage::GotShare { session_id, from }) => {
                if let Some(contact) = self.plan()?.contact_of(from).filter(|_| from != self.me()) {
                    self.events.push(Event::Approved { id: session_id.to_string(), contact });
                }
            }
            CoordinatorToUserMessage::Signing(CoordinatorToUserSigningMessage::Signed { session_id, .. }) => {
                self.events.push(Event::Signed { id: session_id.to_string() });
            }
            CoordinatorToUserMessage::Restoration(CoordinatorRestoration::GotHeldShares {
                held_by, shares, ..
            }) => {
                self.heard_share(held_by, shares)?;
            }
            CoordinatorToUserMessage::Restoration(CoordinatorRestoration::PhysicalBackupEntered(phase)) => {
                let restoration = self.coordinator.restoring().next().map(|r| r.restoration_id);
                if let Some(id) = restoration {
                    let save = self.coordinator.tell_device_to_save_physical_backup(*phase, id);
                    let save: Vec<_> = save.into_iter().collect();
                    self.pass_from_coordinator(save)?;
                }
            }
            _ => {}
        }
        Ok(())
    }

    /// Another member says which share it holds. This phone's own share says which wallet that
    /// must belong to.
    pub(super) fn heard_share(&mut self, held_by: DeviceId, shares: Vec<HeldShare2>) -> Res<()> {
        let mine = self.share().and_then(|s| s.access_structure_ref);
        if self.wallet().is_some() || mine.is_none() {
            return Ok(());
        }
        let [held_share] = <[HeldShare2; 1]>::try_from(shares).map_err(|_| refused("it holds an unexpected share"))?;
        if held_share.access_structure_ref != mine || held_share.needs_consolidation {
            return self.fail("A member's share belongs to a different wallet.");
        }
        let share = RecoverShare { held_by, held_share };
        let key = self.app_key();
        let restoration = self.coordinator.restoring().next().map(|r| r.restoration_id);
        match restoration {
            Some(id) => self
                .coordinator
                .add_recovery_share_to_restoration(id, &share, key)
                .map_err(|e| refused(format!("{e:?}"))),
            None => self
                .coordinator
                .start_restoring_key_from_recover_share(&share, RestorationId::new(&mut OsRng))
                .map_err(refused),
        }
    }
}
