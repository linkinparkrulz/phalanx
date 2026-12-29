//! The encryption of a backup file.

use phalanx_signer::*;

#[test]
fn a_backup_opens_with_its_password_only() {
    let lock = new_backup_lock("crumb-é-otter".into()).unwrap();
    // The second one is written without the password.
    let sealed = ["first", "second"].map(|text| seal_backup(lock.clone(), text.into()).unwrap());
    for (sealed, text) in sealed.iter().zip(["first", "second"]) {
        assert!(!sealed.contains(text) && !lock.locked_key.contains(&lock.public_key));
        let open = |password: &str| open_backup(lock.locked_key.clone(), sealed.clone(), password.into());
        let opened = open("crumb-é-otter").unwrap();
        assert_eq!((opened.contents.as_str(), &opened.lock), (text, &lock));
        assert_eq!(open("crumb-e-otter").err(), Some(BackupError::WrongPassword));
    }
    let other = new_backup_lock("crumb-é-otter".into()).unwrap();
    let mixed = open_backup(other.locked_key, sealed[0].clone(), "crumb-é-otter".into());
    assert_eq!(mixed.err(), Some(BackupError::Damaged));
}

#[test]
fn damaged_files_and_empty_passwords_are_refused() {
    assert_eq!(new_backup_lock("".into()), Err(BackupError::NoPassword));
    let lock = new_backup_lock("password".into()).unwrap();
    let sealed = seal_backup(lock.clone(), "contents ".repeat(20)).unwrap();
    let open = |key: &str, sealed: &str| open_backup(key.into(), sealed.into(), "password".into()).err();
    assert_eq!(open(&lock.locked_key, &sealed), None);
    let end = sealed.rfind("\n-----END").unwrap();
    let swap = |at: usize| {
        let new = if &sealed[at..at + 1] == "A" { "B" } else { "A" };
        format!("{}{new}{}", &sealed[..at], &sealed[at + 1..])
    };
    for bad in [String::new(), sealed[..end].into(), swap(end - 20), swap(200)] {
        assert_eq!(open(&lock.locked_key, &bad), Some(BackupError::Damaged), "{bad}");
    }
    assert_eq!(open("", &sealed), Some(BackupError::Damaged));
}
