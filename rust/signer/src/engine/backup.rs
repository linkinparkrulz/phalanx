//! The written words that bring a share back.

use super::*;

impl Engine {
    pub(super) fn backup(&mut self) -> Res<ShareBackup> {
        let (_, access) = self.existing()?;
        let (me, key) = (self.me(), self.app_key());
        let ask = self.coordinator.request_device_display_backup(me, access.access_structure_ref(), key);
        self.pass_from_coordinator(ask.map_err(refused)?)?;
        self.settle()?;
        self.shown.take().ok_or_else(|| refused("the backup couldn't be read"))
    }

    pub fn backup_words(&mut self) -> Res<BackupWords> {
        let backup = self.backup()?;
        Ok(BackupWords {
            share_number: backup.index().try_into().map_err(|_| refused("the share number is too large"))?,
            words: backup.to_words().iter().map(|w| w.to_string()).collect(),
        })
    }

    pub fn check_backup(&mut self, typed: BackupWords) -> Res<bool> {
        let typed = parse_words(&typed)?;
        let is_same = self.backup()? == typed;
        if is_same {
            self.db.set("backup_checked", b"")?;
        }
        Ok(is_same)
    }

    pub fn enter_words(&mut self, typed: BackupWords) -> Res<()> {
        parse_words(&typed)?;
        if !self.plan()?.is_recovery || self.share().is_some() || self.db.has("words")? {
            return Err(invalid("this wallet isn't waiting for recovery words"));
        }
        // Kept until the share is rebuilt, so a restart doesn't mean typing them again.
        self.db.set("words", &Zeroizing::new(encode(&(typed.share_number, typed.words.clone()))))?;
        self.use_words(true)?;
        self.settle()
    }

    /// Hands the typed words to the signer once the organiser has asked for them.
    pub(super) fn use_words(&mut self, tell_organiser: bool) -> Res<()> {
        let (Some(words), Some(phase)) = (self.db.get("words")?.map(Zeroizing::new), self.enter.clone()) else {
            return Ok(());
        };
        let (share_number, words) = decode(&words)?;
        let backup = parse_words(&BackupWords { share_number, words })?;
        let messages: Vec<_> =
            self.signer.tell_coordinator_about_backup_load_result(phase, backup).into_iter().collect();
        if tell_organiser {
            let organiser = self.plan()?.devices()[0];
            self.pass_from_signer(organiser, messages)?;
        }
        Ok(())
    }
}

pub(super) fn parse_words(typed: &BackupWords) -> Res<ShareBackup> {
    let words: Vec<String> = typed.words.iter().map(|w| w.trim().to_uppercase()).collect();
    let words: Vec<&str> = words.iter().map(String::as_str).collect();
    let words = words.try_into().map_err(|_| invalid("a backup has exactly 25 words"))?;
    if typed.share_number == 0 {
        return Err(invalid("the share number starts at 1"));
    }
    ShareBackup::from_words(typed.share_number, words).map_err(|_| VaultError::WrongWords)
}
