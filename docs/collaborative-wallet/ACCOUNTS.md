**Accounts, backup and recovery**

Yumitori holds two categories of account. Personal accounts come from the user's own seed. Collaborative accounts need several people. They appear side by side, but never share keys, signing or recovery.

The backup findings come from desktop tests and source reading on 2026-12-27, with disposable wallets and no phone. Anything marked **proposed** is not approved yet. [Phase 0F](ROADMAP.md) lists what is left.

## Personal accounts

One BIP39 seed, with its BIP39 passphrase if it has one, produces all of these:

| Account | Standard | Mainnet path | Address or code | Default |
|---|---|---|---|---|
| Deposit | BIP84 | `m/84'/0'/0'` | `bc1q` | Created and visible. Default for receive and change |
| Taproot | BIP86 | `m/86'/0'/0'` | `bc1p` | Derivable, optionally visible. Shown when funded |
| PayNym | BIP47 | `m/47'/0'/0'` | `PM8T` | Created, visible through PayNyms |
| Legacy | BIP44 | `m/44'/0'/0'` | `1` | Recovery only. Shown when funded |
| Nested SegWit | BIP49 | `m/49'/0'/0'` | `3` | Recovery only. Shown when funded |

- On testnet the standards use coin type `1'` and testnet address prefixes. The testnet PayNym path is `m/47'/1'/0'`. Its code also starts with `PM8T`, so a code never reveals its network.
- Do not encourage personal Taproot deposits. Support the account mainly to find and spend existing funds, such as those from Stack Wallet or Sparrow.
- Dojo 1.30.0 refuses a BIP86 extended key. Register personal Taproot addresses one by one, including a gap of unused ones, as for collaborative wallets.
- The PayNym belongs to the person, not to any one collaborative wallet.

### Passphrase for a new wallet

Creating a wallet walks the user through rolling a BIP39 passphrase with physical dice, as in Jordan's [Ashigaru Desktop](https://github.com/linkinparkrulz/ashigaru-desktop).

- **Five dice per word**, looked up in the EFF Long Wordlist of 7,776 words. Each word adds about 12.9 bits.
- **At least six words**, about 77.5 bits. The user can add more.
- **Real dice only.** The app never rolls for the user or suggests words.
- **Join the words with dashes**, and tell the user that the dashes are part of the passphrase. The text on screen, the fingerprint and the wallet must all use the same string.
- **Show the master fingerprint** with the finished passphrase. It is how the user checks later that they typed the passphrase correctly.
- **Without dice**, the user can stop and come back, or type their own passphrase twice. It cannot be empty. Warn about a weak one, but do not block it.
- Bundle the word list, check it against a fixed SHA-256 hash and stop if it differs. It is licensed under CC BY 3.0 US, so credit the EFF on the licenses screen.
- Treat dice rolls like recovery words: never copy, log or save them.

Restoring a wallet accepts the passphrase it already has, or none.

## Collaborative accounts

Each is an independent FROST Taproot wallet: 2-of-2, 2-of-3 or 3-of-5. Users may name them, for example, Joint Account, Family Vault or Business Treasury.

| Property | BIP84 | BIP86 | FROST |
|---|---|---|---|
| Address type | P2WPKH | P2TR | P2TR |
| One person can sign | Yes | Yes | No |
| Derived entirely from the personal seed | Yes | Yes | No |
| Personal words can recover it | Generally, with passphrase and paths | Generally, with passphrase and paths | No |
| Needs setup with other people | No | No | Yes |
| Backup beyond the words | Mainly metadata | Mainly metadata | Share recovery material and the exact descriptor |

- Two people restoring their own wallets get two personal Taproot accounts, never a shared wallet. A shared wallet always starts with distributed setup.
- Never derive a FROST share from the personal seed. The FROST address path is not the BIP86 path.
- No collaborative wallet operation may require a funded personal account.
- Never add collaborative balances to the personal spendable balance.

## What each recovery method restores

| Method | Personal accounts | PayNym identity | FROST participation |
|---|---|---|---|
| BIP39 words and passphrase | Yes | Yes | No |
| `ashigaru.txt` | Supported accounts | Yes | No |
| `samourai.txt` | Supported accounts | Yes | No |
| Complete `yumitori.txt` (proposed) | Yes | Yes | Yes, for wallets it covers |
| Collaborative recovery material alone | No | No | Yes, for the same wallet |

BIP39 words do not guarantee that every wallet finds the same accounts. Stack Wallet and Sparrow use the same standard paths, according to their source, but Sparrow also lets people open numbered accounts. Look beyond account 0 and offer account discovery settings.

Words bring back the PayNym and payments received. Labels, frozen coins and private contact names exist only in a backup file.

One person's backup restores one share. It never spends alone.

- **One lost phone:** its share can be restored without the other members restoring theirs, if the backup also holds the wallet's public polynomial. Tested on a desktop for 2-of-2, 2-of-3 and 3-of-5. The restored share then signed with members who had kept their phones.
- **In the messages test app since 0.5:** a member restores alone and the others accept the new phone. See [how it works](../backup.md). It has not been tried on real phones.
- **The lost phone's share keeps working.** Restoring does not cancel it. After a theft, members should move the funds to a new wallet.

## Yumitori backup: `yumitori.txt` (proposed)

One versioned, encrypted file for the user to keep. Apart from the password, version 1 below is a **proposal**. The messages test app writes and restores [the shared wallet part](../backup.md). The format is not approved and not independently reviewed.

| Part | Contents |
|---|---|
| General | Format version, creation date, app version, network, recovery compatibility information |
| Personal | Seed data, passphrase and whether it was used exactly as typed, wallet creation date, accounts with next receive and change numbers, PayNym identity, contacts with payment counters and notification transactions, labels and supported UTXO metadata, preferences, Dojo pairing |
| Imported | Source format, special accounts found, and data Yumitori does not understand, kept as it was |
| Each collaborative wallet | Wallet identifier and name, threshold, members and their payment codes, exact receive and change descriptors, the wallet's public polynomial, this member's share number and 25 words, next address numbers, wallet format and Frostsnap versions |

**Encryption.** Use [age](https://age-encryption.org/v1), a published file encryption format with existing libraries. The file holds two locked parts: a random unlocking key, locked with the user's password, and the content, which only that key opens. The standard `age` program opened the test file, so recovery does not depend on Yumitori. Store labels as [BIP329](https://bips.dev/329/).

**Password.** The wallet's BIP39 passphrase opens the file, as in Ashigaru. This is decided. Whoever guesses the passphrase and has the file gets everything in it, and an old `ashigaru.txt` with the same passphrase is easier to crack.

- New wallets always have a passphrase, normally [rolled with dice](#passphrase-for-a-new-wallet), so the backup needs no other password.
- Only a restored wallet without a passphrase, or an app that holds restored collaborative participation and no personal wallet, needs a separate backup password (proposed).

**Automatic updates.** The phone keeps only the public half of the key. It can write a new backup after a change, but stores no password and cannot open the file. Update when a collaborative wallet is created or joined, when required recovery material changes, or when important metadata changes.

Rules:

- **Never include signing state:** nonces, signing sessions, the signer's database or device keys. Restoring old signing state can make members reuse a nonce, which can expose their key shares. A restored phone makes a new device key and new nonces. Leave out the app PIN too.
- Either part, personal or collaborative, can be restored or exported without the other. Offer separate exports as an advanced option. A complete file can hold personal spending authority and a share of each collaborative wallet, so it needs its own security review.
- Refuse a newer version with a clear message.
- Save, read back and compare a new file before dropping the previous one.
- A backup made before joining a wallet cannot restore that wallet. Say clearly when a **new backup is required**. Show the last backup's date and the wallets it covers, because someone who can reach the file could replace it with an older one.

Text for the backup screen:

> **Back up Yumitori**
>
> Your encrypted backup contains your personal wallet and your participation in collaborative wallets.
>
> Your recovery words alone do not restore collaborative signing authority.

## Ashigaru and Samourai backups

`ashigaru.txt` is Samourai's format under a new name. Every version holds the seed data and the passphrase.

| Version | Written by | Encryption |
|---|---|---|
| No version number | Samourai, March 2016 to July 2017 | AES-256-CBC, key from 5,000 rounds of PBKDF2 with SHA-1 |
| 1 | Samourai, July 2017 to December 2020 | The same, wrapped in JSON |
| 2 | Samourai since December 2020, and Ashigaru | AES-256-CBC, key from 15,000 rounds of PBKDF2 with SHA-256 |

| Claim | Evidence |
|---|---|
| All three versions open, with matching accounts and PayNym on mainnet and testnet | Tested with files made by Ashigaru 1.2.0's own code on a simulated Android |
| A BIP86 account can be added without changing the file | Tested |
| Samourai's app writes the same formats | Read in its source; the app was not run |
| A file from the real app on a phone, and contacts on the live PayNym service | Not tested |

- **The file's password is the BIP39 passphrase.** There is no separate one, and a wallet without a passphrase never gets a backup file.
- **Accented passphrases need care.** Ashigaru and Samourai skip BIP39's text normalization for characters such as é, so other software opens a different wallet from the same words and passphrase. When importing a file, derive with the passphrase exactly as typed. When restoring from words with such a passphrase, check both wallets.
- **Import only, proposed.** Do not export to `ashigaru.txt` or `samourai.txt`. It would write new files with weaker encryption that cannot hold collaborative wallets.

An import must:

1. Copy the file into memory and never write to the original.
2. Identify the format and version. Refuse unknown versions with a clear message, but accept leftover text after a complete file, which Ashigaru can leave behind.
3. Decrypt locally. Try the password as typed, then its other standard text forms.
4. Check the result against the payment code stored in the file.
5. Take the network from the file, not from the app.
6. Restore the personal wallet and its BIP47 identity. Look up the existing PayNym instead of registering another.
7. Discover supported existing accounts, then derive the BIP86 account.
8. Preserve supported metadata, such as labels, frozen coins and payment relationships. Skip the app PIN, half-finished transactions, and Ricochet and Cahoots queues.
9. Synchronize through the Dojo the user selects. Ask before using a Dojo pairing found in the file.
10. Offer a new Yumitori backup, then creating or joining collaborative wallets.

### Special accounts

Never merge these into Deposit. Identify them, preserve their data and show that they exist, but do not offer them as spendable. All use `m/84'/0'/N'`, with coin type `1'` on testnet.

| Account | N | Note |
|---|---|---|
| Premix | 2147483645 | Whirlpool |
| Postmix | 2147483646 | Whirlpool. Can also hold nested SegWit and legacy coins |
| Bad bank | 2147483644 | Whirlpool leftovers |
| Ricochet | 2147483647 | Payments passing through extra hops |
| Swap deposit, refund and ASB | 2147483643, 2147483642, 2147483641 | Defined in Ashigaru's code but not recorded in its backup |

### Two apps, one wallet

Someone may keep using Ashigaru with the same seed. From reading the source, not from running both:

- Two apps on one Dojo catch up once a payment appears, but can offer the same unused address before that. The result is address reuse, not lost money.
- Check a contact's payment counter on the Dojo before each PayNym payment, as Ashigaru does.
- Labels and frozen coins never travel between the apps, so Yumitori could spend a coin frozen in Ashigaru. Warn about this.

Test both apps against one Dojo before release, including change addresses and pending transactions.

### Disposable wallets only

Until the independent review passes, never import a wallet or backup that has ever held real funds. An import gives Yumitori the keys to everything in it.
