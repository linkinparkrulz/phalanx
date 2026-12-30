//! Bringing back one member's share on a new phone, while the others keep theirs.
//!
//! The new phone has a new device key and new nonces, so nothing the lost phone knew about signing
//! is used again. The others keep talking to the lost phone until each owner accepts the new one.

use super::*;

impl Engine {
    pub fn wallet_record(&self) -> Res<WalletRecord> {
        let (_, access) = self.existing()?;
        let key = self
            .coordinator
            .root_shared_key(access.access_structure_ref(), self.app_key())
            .ok_or_else(|| refused("the wallet's public key can't be read"))?;
        let plan = self.plan()?.clone();
        let holders = access.device_to_share_indicies();
        let number = |device| {
            let index = holders.get(device).ok_or(VaultError::NotReady)?;
            u32::try_from(*index).map_err(|_| refused("a share number is too large"))
        };
        let share_numbers = plan.devices().iter().map(number).collect::<Res<_>>()?;
        Ok(WalletRecord { plan, share_numbers, public_polynomial: key.to_bytes() })
    }

    pub fn restore(&mut self, record: WalletRecord, typed: BackupWords) -> Res<()> {
        if self.plan.is_some() {
            return Err(invalid("this wallet already has a plan"));
        }
        let key = record.check()?;
        let backup = parse_words(&typed)?;
        let place = record.share_numbers.iter().position(|n| *n == typed.share_number);
        let place = place.ok_or_else(|| invalid("this share number isn't in the wallet"))?;
        let mut plan = record.plan.clone();
        plan.members[place].device = self.me().to_string();
        plan.check()?;
        let purpose = KeyPurpose::Bitcoin(plan.network.bitcoin());

        let wrong = || invalid("these words belong to a different wallet");
        let index = share_index(typed.share_number)?;
        if backup.share_image().non_zero() != Some(key.share_image(index)) {
            return Err(wrong());
        }

        // Frostsnap checks them again before it saves the share. Its answers are for a coordinator that
        // asked, and here nobody did. Words from an earlier attempt must not count.
        self.signer.clear_tmp_data();
        let phase = EnterBackupPhase { enter_physical_id: EnterPhysicalId::new(&mut OsRng) };
        let _ = self.signer.tell_coordinator_about_backup_load_result(phase, backup);
        let consolidate =
            CoordinatorToDeviceMessage::Restoration(RestoreRequest::Consolidate(Box::new(ConsolidateBackup {
                share_index: index,
                root_shared_key: key.clone(),
                key_name: plan.name.clone(),
                purpose,
            })));
        let out = self.signer.recv_coordinator_message(consolidate, &mut OsRng).map_err(|_| wrong())?;
        for send in out {
            let DeviceSend::ToUser(user) = send else { continue };
            let DeviceToUserMessage::Restoration(r) = *user else { continue };
            if let SignerRestoration::ConsolidateBackup(phase) = *r {
                let _ = self.signer.finish_consolidation(&mut Prf(&self.secrets.derivation), phase, &mut OsRng);
            }
        }
        let wallet = AccessStructureRef::from_root_shared_key(&key);
        if self.share().and_then(|s| s.access_structure_ref) != Some(wallet) {
            return Err(refused("the share wasn't saved"));
        }

        // The coordinator learns who holds which share from the record, so it needn't ask anyone.
        let restoration = RestorationId::new(&mut OsRng);
        for (i, (held_by, number)) in plan.devices().into_iter().zip(&record.share_numbers).enumerate() {
            let held_share = held_share(&plan, &key, purpose, share_index(*number)?);
            let share = RecoverShare { held_by, held_share };
            if i == 0 {
                self.coordinator.start_restoring_key_from_recover_share(&share, restoration).map_err(refused)?;
            } else {
                let added = self.coordinator.add_recovery_share_to_restoration(restoration, &share, self.app_key());
                added.map_err(|e| refused(format!("{e:?}")))?;
            }
        }
        let made = self.coordinator.finish_restoring(restoration, self.app_key(), &mut OsRng);
        if made.ok() != Some(wallet) {
            return Err(refused("the wallet couldn't be rebuilt from its record"));
        }

        self.db.set("restored", b"")?;
        self.db.set("backup_checked", b"")?;
        self.set_plan(plan)?;
        for contact in self.others()? {
            self.db.add_peer(&contact)?;
        }
        self.settle()
    }

    /// Shown on the new phone and on the phone of whoever is asked to accept it.
    pub fn phone_code(&self, contact: &str, device: &str) -> Res<String> {
        let (master, _) = self.wallet().ok_or(VaultError::NotReady)?;
        let plan = self.plan()?;
        plan.device_of(contact).ok_or_else(|| invalid("not a member of this wallet"))?;
        let device = parse_device(device)?.to_string();
        let what = ("Phalanx new phone", &plan.setup_id, master.to_bytes().to_vec(), contact, device);
        Ok(short_code(&encode(&what)))
    }

    pub fn replace_phone(&mut self, contact: &str, device: &str) -> Res<()> {
        if !self.is_ready()? && !self.db.has("restored")? {
            return Err(VaultError::NotReady);
        }
        let (_, access) = self.wallet().ok_or(VaultError::NotReady)?;
        let new = parse_device(device)?;
        let mut plan = self.plan()?.clone();
        let old = plan.device_of(contact).filter(|d| *d != self.me());
        let old = old.ok_or_else(|| invalid("not another member of this wallet"))?;
        if plan.devices().contains(&new) || self.db.old_phones()?.iter().any(|(d, _)| *d == new.to_string()) {
            return Err(invalid("this phone is already in use, or was replaced before"));
        }
        let index = *access.device_to_share_indicies().get(&old).ok_or(VaultError::NotReady)?;
        let key = self.coordinator.root_shared_key(access.access_structure_ref(), self.app_key());
        let key = key.ok_or(VaultError::NotReady)?;

        // The lost phone can't finish these, and the new one doesn't know them.
        let open = self.coordinator.active_signing_sessions();
        let waiting: Vec<_> =
            open.filter(|s| s.init.nonces.contains_key(&old)).map(|s| s.session_id().to_string()).collect();
        for id in waiting {
            self.cancel(&id)?;
        }
        for (id, from, ..) in self.db.requests()? {
            if from == contact {
                self.requests.retain(|i, _| i.0[..] != id[..]);
                self.db.forget_request(&id)?;
            }
        }
        // Erases the nonces promised to the lost phone, which also makes room for the new one's.
        for stream in self.db.take_streams(contact)? {
            let slot =
                self.slots.iter().find(|s| (*s).clone().nonce_stream_id().is_some_and(|i| i.0[..] == stream[..]));
            if let Some(slot) = slot {
                slot.erase();
            }
        }

        let wallet = access.access_structure_ref();
        self.coordinator.delete_share(wallet, old).map_err(refused)?;
        let purpose = self.purpose()?;
        let share = RecoverShare { held_by: new, held_share: held_share(&plan, &key, purpose, index) };
        self.coordinator.recover_share(wallet, &share, self.app_key()).map_err(|e| refused(format!("{e:?}")))?;

        self.db.add_old_phone(&old.to_string(), contact)?;
        self.db.restart_peer(contact)?;
        for member in plan.members.iter_mut().filter(|m| m.contact == contact) {
            member.device = new.to_string();
        }
        self.set_plan(plan)?;
        self.ask_nonces(&[new].into())?;
        self.settle()
    }

    /// A restored phone can be used once enough members have accepted it, even if others are away.
    pub(super) fn link_restored(&mut self) -> Res<bool> {
        if !self.db.has("asked_nonces")? {
            self.db.set("asked_nonces", b"")?;
            self.ask_nonces(&self.plan()?.devices().into_iter().collect())?;
            return Ok(true);
        }
        if self.linked()?.len() + 1 < self.plan()?.threshold as usize || !self.has_nonces_of(self.me()) {
            return Ok(false);
        }
        self.db.set("ready", b"")?;
        self.events.push(Event::Ready);
        self.load_requests()?;
        Ok(true)
    }

    /// The other members whose nonces this phone has, so it can ask them to sign.
    pub(super) fn linked(&self) -> Res<Vec<String>> {
        let plan = self.plan()?;
        let others = self.others()?;
        Ok(others.into_iter().filter(|c| plan.device_of(c).is_some_and(|d| self.has_nonces_of(d))).collect())
    }

    fn has_nonces_of(&self, device: DeviceId) -> bool {
        !self.coordinator.nonces_available(device).is_empty()
    }

    fn set_plan(&mut self, plan: Plan) -> Res<()> {
        self.db.set("plan", &encode(&plan))?;
        self.plan = Some(plan);
        Ok(())
    }
}

impl WalletRecord {
    /// Returns the wallet's public key if the record makes sense.
    fn check(&self) -> Res<SharedKey> {
        self.plan.check()?;
        let numbers: BTreeSet<_> = self.share_numbers.iter().collect();
        let key = SharedKey::from_slice(&self.public_polynomial).filter(|k| k.to_bytes() == self.public_polynomial);
        match key {
            Some(key)
                if key.threshold() == self.plan.threshold as usize
                    && numbers.len() == self.plan.members.len()
                    && self.share_numbers.len() == numbers.len()
                    && !numbers.contains(&0) =>
            {
                Ok(key)
            }
            _ => Err(invalid("the wallet's backup record is damaged")),
        }
    }
}

fn share_index(number: u32) -> Res<ShareIndex> {
    Scalar::<Public, _>::from(number).non_zero().ok_or_else(|| invalid("the share number starts at 1"))
}

fn held_share(plan: &Plan, key: &SharedKey, purpose: KeyPurpose, index: ShareIndex) -> HeldShare2 {
    HeldShare2 {
        access_structure_ref: Some(AccessStructureRef::from_root_shared_key(key)),
        share_image: key.share_image(index),
        threshold: Some(plan.threshold),
        key_name: Some(plan.name.clone()),
        purpose: Some(purpose),
        needs_consolidation: false,
    }
}

fn parse_device(device: &str) -> Res<DeviceId> {
    device.parse().map_err(|_| invalid("the new phone's key isn't valid"))
}
