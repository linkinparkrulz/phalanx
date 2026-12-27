**Accounts, backup and recovery**

Phalanx holds two categories of account. Personal accounts come from the user's own seed. Collaborative accounts need several people. They appear side by side, but never share keys, signing or recovery.

Anything marked **pending** waits for the backup research in [Phase 0F](ROADMAP.md). Do not build on it or promise it to users yet.

## Personal accounts

One BIP39 seed, with an optional BIP39 passphrase, produces all of these:

| Account | Standard | Mainnet path | Address or code | Default |
|---|---|---|---|---|
| Deposit | BIP84 | `m/84'/0'/0'` | `bc1q` | Created and visible. Default for receive and change |
| Taproot | BIP86 | `m/86'/0'/0'` | `bc1p` | Derivable, optionally visible. Shown when funded |
| PayNym | BIP47 | `m/47'/0'/0'` | `PM8T` | Created, visible through PayNyms |
| Legacy | BIP44 | `m/44'/0'/0'` | `1` | Recovery only. Shown when funded |
| Nested SegWit | BIP49 | `m/49'/0'/0'` | `3` | Recovery only. Shown when funded |

- On testnet the standards use coin type `1'` and testnet address prefixes. Confirm the BIP47 path that existing wallets use on testnet before relying on it.
- Do not encourage personal Taproot deposits. Support the account mainly to find and spend existing funds, such as those from Stack Wallet or Sparrow.
- Dojo 1.30.0 refuses a BIP86 extended key. Register personal Taproot addresses one by one, including a gap of unused ones, as for collaborative wallets.
- The PayNym belongs to the person, not to any one collaborative wallet.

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
| `ashigaru.txt` (pending) | Supported accounts | Yes | No |
| `samourai.txt` (pending) | Supported accounts | Yes | No |
| Complete `phalanx.txt` (pending) | Yes | Yes | Yes, within what the signing library supports |
| Collaborative recovery material alone | No | No | Yes, within the same limits |

BIP39 words do not guarantee that every wallet finds the same accounts. That depends on the original wallet's paths, account indexes and BIP47 implementation. Offer account discovery settings where needed.

One person's backup restores one share. It never spends alone. Rebuilding a shared wallet from written backups currently needs a threshold of members to restore together. Replacing one lost phone while the others keep theirs is not built, so do not promise it.

## Phalanx backup: `phalanx.txt`

A new, versioned, encrypted format, and one file for the user to keep. The contents below are requirements. The file layout, encryption and share recovery mechanism are **pending** until the Ashigaru, Samourai and Frostsnap implementations have been reviewed.

| Part | Contents |
|---|---|
| Personal | Wallet recovery material, whether a BIP39 passphrase is required, account derivation and indexes, receive and change discovery state, BIP47 metadata, PayNym identity, contacts, supported UTXO metadata, transaction labels, preferences |
| Collaborative, per wallet | Wallet identifier and name, threshold, participant identifiers, public configuration with the exact descriptor, public verification material, this participant's recovery material in the library's supported form, address discovery state, wallet format and protocol versions |
| Application | Backup format version, wallet and backup creation dates, network, app version, recovery compatibility information |

- **Never include signing state.** No private nonces, signing sessions or signer database. Restoring old signing state can make members reuse a nonce, which can expose their key shares. A restored participant starts with fresh signing state.
- Keep the personal and collaborative parts distinct inside the file, so either can be restored without the other.
- Offer separate recovery exports as an advanced option. A complete file is extremely sensitive: it can hold both personal spending authority and a share of each collaborative wallet. It needs its own security review.
- Update the backup when a collaborative wallet is created or joined, when required recovery material changes, or when important metadata changes. How to do this without weakening the encryption is pending.
- A backup made before joining a wallet cannot restore that wallet. Say clearly when a **new backup is required**, and which wallets the last one covers.

Text for the backup screen:

> **Back up Phalanx**
>
> Your encrypted backup contains your personal wallet and your participation in collaborative wallets.
>
> Your recovery words alone do not restore collaborative signing authority.

## Importing an existing wallet

| Format | Import | Export |
|---|---|---|
| `samourai.txt` | Verified versions (pending) | Possibly, personal data only |
| `ashigaru.txt` | Verified versions (pending) | Possibly, personal data only |
| `phalanx.txt` | Yes | Yes |

An import must:

1. Identify the format and version. Refuse unknown versions with a clear message.
2. Decrypt and validate locally with the credentials the user supplies.
3. Restore the personal wallet and its BIP47 identity.
4. Look up the existing PayNym instead of registering another.
5. Discover supported existing accounts, then derive the BIP86 account.
6. Synchronize through the Dojo the user selects.
7. Preserve supported metadata, such as labels and payment relationships.
8. Offer a new Phalanx backup, then creating or joining collaborative wallets.

The original file is never overwritten or changed. Adding a BIP86 account does not need a change to it: if the file yields the original seed, any compatible wallet can derive that account again. Whether each version yields the seed is pending.

**Specialized accounts.** Never merge accounts such as postmix into Deposit. Identify unsupported accounts, preserve their data and show that they exist, but do not offer them as spendable.

**Two apps, one wallet.** Someone may keep using Ashigaru with the same seed. Address indexes, BIP47 payment indexes, change addresses and pending transactions can then disagree. Test and document this before release.

**Disposable wallets only.** Until the independent review passes, never import a wallet or backup that has ever held real funds. An import gives Phalanx the keys to everything in it.
