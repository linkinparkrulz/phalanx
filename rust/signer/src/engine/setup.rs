//! What happens between an invitation and a wallet that is ready to use.

use super::*;

impl Engine {
    pub fn join(&mut self, plan: Plan) -> Res<()> {
        plan.check()?;
        if self.plan.is_some() {
            return Err(invalid("this wallet already has a plan"));
        }
        if !plan.devices().contains(&self.me()) {
            return Err(invalid("the plan doesn't include this phone's key"));
        }
        self.db.set("plan", &encode(&plan))?;
        self.plan = Some(plan.clone());
        for contact in self.others()? {
            self.db.add_peer(&contact)?;
        }
        if self.is_organiser() {
            let messages = if plan.is_recovery {
                let id = RestorationId::new(&mut OsRng);
                let purpose = self.purpose()?;
                self.coordinator.start_restoring_key(plan.name.clone(), Some(plan.threshold), purpose, id);
                let ask = |device| {
                    let id = EnterPhysicalId::new(&mut OsRng);
                    self.coordinator.tell_device_to_load_physical_backup(id, device).into_iter().collect::<Vec<_>>()
                };
                plan.devices().into_iter().flat_map(ask).collect::<Vec<_>>()
            } else {
                self.db.set("keygen_begun", b"")?;
                let purpose = self.purpose()?;
                let begin = BeginKeygen::new(plan.devices(), plan.threshold, plan.name.clone(), purpose, &mut OsRng);
                self.coordinator.begin_keygen(begin, &mut OsRng).map_err(refused)?.into_iter().collect()
            };
            self.pass_from_coordinator(messages)?;
        }
        self.settle()
    }

    /// The owner says the code on every phone is the same.
    pub fn confirm_code(&mut self) -> Res<()> {
        if self.failure()?.is_some() || !self.all_vouched()? {
            return Err(invalid("the other phones haven't all shown the same code yet"));
        }
        let phase = self.check.take().ok_or_else(|| invalid("there is no code to confirm"))?;
        let ack = self.signer.keygen_ack(*phase, &mut Prf(&self.secrets.derivation), &mut OsRng).map_err(refused)?;
        self.db.set("confirmed", b"")?;
        let organiser = self.plan()?.devices()[0];
        self.pass_from_signer(organiser, ack.into_iter().collect())?;
        self.settle()
    }

    /// Every other member has sent this phone's plan and session, each over its own channel.
    pub(super) fn all_vouched(&self) -> Res<bool> {
        let Some(session) = self.session else { return Ok(false) };
        Ok(self.others()?.iter().all(|c| self.vouches.get(c) == Some(&session)))
    }

    pub(super) fn vouched(&mut self, from: &str, plan: [u8; 32], session: [u8; 32]) -> Res<()> {
        if plan != self.plan()?.hash() {
            return self.fail(&format!("{from} was sent a different plan for this wallet."));
        }
        self.vouches.insert(from.into(), session);
        self.compare_vouches()
    }

    pub(super) fn compare_vouches(&mut self) -> Res<()> {
        let Some(session) = self.session else { return Ok(()) };
        if let Some((contact, _)) = self.vouches.iter().find(|(_, s)| **s != session) {
            let reason = format!("{contact} saw a different setup. Someone may be interfering.");
            return self.fail(&reason);
        }
        if self.all_vouched()? {
            self.events.push(Event::CodeReady { code: self.code(session)? });
        }
        Ok(())
    }

    /// Ends this setup for good. Only possible before the wallet is first ready, so never with coins in
    /// it. A restored phone's wallet may hold coins, so nothing another member sends can end it.
    pub(super) fn fail(&mut self, reason: &str) -> Res<()> {
        if self.is_ready()? || self.db.has("restored")? || self.failure()?.is_some() {
            return Ok(());
        }
        self.db.set("failed", reason.as_bytes())?;
        self.local.clear();
        (self.check, self.session) = (None, None);
        for contact in self.others()? {
            self.db.queue(&contact, &encode(&Body::Abort))?;
        }
        self.events.push(Event::SetupFailed { reason: reason.into() });
        Ok(())
    }

    /// Moves setup forward as far as it can go without the other phones.
    pub(super) fn advance(&mut self) -> Res<bool> {
        if self.plan.is_none() || self.failure()?.is_some() || self.is_ready()? {
            return Ok(false);
        }
        if self.db.has("restored")? {
            return self.link_restored();
        }
        let plan = self.plan()?.clone();
        let everyone: BTreeSet<_> = plan.devices().into_iter().collect();
        if plan.is_recovery && self.wallet().is_none() && self.is_organiser() {
            return self.finish_recovery(&plan, &everyone);
        }
        let Some(share) = self.share() else { return Ok(false) };
        if !self.db.has("sent_joined")? {
            self.db.set("sent_joined", b"")?;
            for contact in self.others()? {
                self.db.queue(&contact, &encode(&Body::Joined))?;
            }
        }
        let joined = self.db.joined()?;
        if !self.others()?.iter().all(|c| joined.contains(c)) {
            return Ok(false);
        }
        let Some((_, access)) = self.wallet() else {
            // This phone didn't organise the setup, so it learns who holds which share by asking.
            if !self.db.has("asked_shares")? {
                self.db.set("asked_shares", b"")?;
                for device in everyone {
                    let messages: Vec<_> = self.coordinator.request_held_shares(device).collect();
                    self.pass_from_coordinator(messages)?;
                }
                return Ok(true);
            }
            let Some(known) = self.coordinator.restoring().next() else { return Ok(false) };
            if known.access_structure.held_shares.len() < everyone.len() {
                return Ok(false);
            }
            let key = self.app_key();
            let found = self.coordinator.finish_restoring(known.restoration_id, key, &mut OsRng);
            if found.ok() != share.access_structure_ref {
                self.fail("The other members' shares don't belong to the same wallet.")?;
            }
            return Ok(true);
        };
        let holders: BTreeSet<_> = access.device_to_share_indicies().into_keys().collect();
        let is_same_wallet = Some(access.access_structure_ref()) == share.access_structure_ref;
        if !is_same_wallet || holders != everyone || access.threshold() != plan.threshold {
            self.fail("The wallet that was made doesn't match the plan.")?;
            return Ok(true);
        }
        if !self.db.has("asked_nonces")? {
            self.db.set("asked_nonces", b"")?;
            self.ask_nonces(&everyone)?;
            return Ok(true);
        }
        if everyone.iter().all(|d| !self.coordinator.nonces_available(*d).is_empty()) {
            self.db.set("ready", b"")?;
            self.events.push(Event::Ready);
            self.load_requests()?;
            return Ok(true);
        }
        Ok(false)
    }

    /// The organiser's part of a recovery, once every member's words have arrived.
    pub(super) fn finish_recovery(&mut self, plan: &Plan, everyone: &BTreeSet<DeviceId>) -> Res<bool> {
        let Some(state) = self.coordinator.restoring().next() else { return Ok(false) };
        if state.access_structure.held_shares.len() < everyone.len() {
            return Ok(false);
        }
        let key = self.app_key();
        let problem = "These words don't all belong to the same wallet, or two members used the same ones.";
        let Ok(access) = self.coordinator.finish_restoring(state.restoration_id, key, &mut OsRng) else {
            self.fail(problem)?;
            return Ok(true);
        };
        let found = self.coordinator.get_access_structure(access).expect("just restored");
        if found.threshold() != plan.threshold || found.device_to_share_indicies().len() != everyone.len() {
            self.fail(problem)?;
            return Ok(true);
        }
        for device in everyone {
            let message = self.coordinator.consolidate_pending_physical_backups(*device, access, key);
            let message = message.map_err(|e| refused(format!("{e:?}")))?;
            self.pass_from_coordinator(message.into_iter().collect())?;
        }
        Ok(true)
    }

    pub(super) fn ask_nonces(&mut self, devices: &BTreeSet<DeviceId>) -> Res<()> {
        let request = self.coordinator.maybe_request_nonce_replenishment(devices, STREAMS, &mut OsRng);
        self.pass_from_coordinator(request.into_iter().collect())
    }

    /// Refusals and cancellations use up nonces without replacing them.
    pub(super) fn top_up(&mut self, devices: impl IntoIterator<Item = DeviceId>) -> Res<()> {
        let low: BTreeSet<_> = devices
            .into_iter()
            .filter(|d| {
                let left = self.coordinator.nonces_available(*d);
                left.values().any(|n| *n < MIN_NONCES_BEFORE_REQUEST)
            })
            .collect();
        if low.is_empty() {
            Ok(())
        } else {
            self.ask_nonces(&low)
        }
    }
}
