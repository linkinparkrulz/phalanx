# Backup and recovery of shared wallets

`features/backup` writes `yumitori.txt` and restores from it. So far it covers shared wallets, in the messages test app on Testnet4.
Apps before 0.10.0 called the file `phalanx.txt`. Those files still open, because only the name changed.
[The signing library](signing-library.md#backup-and-recovery) restores the share, and [the spec](collaborative-wallet/ACCOUNTS.md) has the plan
for the finished wallet. **None of this has been independently reviewed.**

**A shared wallet can't be found again from words alone.** Everybody has to keep a file of their own.
One file restores one share, so a 2 of 3 wallet needs two people's files if every phone is gone.

## Coming back

| What is lost | What it takes |
|---|---|
| One phone | Its backup file and password, and enough other members who accept the new phone |
| All phones | Backup files and passwords from enough members, 2 in a 2 of 3 wallet, who accept each other's new phones |
| One backup file, but no phone | Nothing yet. Make a new backup on that phone |
| More phones and files than the wallet can spare | The coins can't be reached any more |

1. In a new install, the member chooses the file and types its password. The app then shows the same wallet, addresses and people.
2. The new phone has a new device key, so the others have to accept it. Both apps show the same code, which the two people compare
   outside the app. **Whoever is accepted sees payment requests, so the comparison matters.** Signing still takes the share.
3. The restored member accepts the others' new phones too, if they have any. Then the wallet can pay again.

The lost phone's share isn't switched off. If somebody may get into that phone, move the coins to a new wallet.

## Finding the coins again

A shared wallet isn't a list of loose addresses. All its addresses come in a fixed order from its public key material, which is in every member's
backup. The app works them out again and asks the Dojo about each, until 20 in a row were never used.
The backup also says how far the wallet had come, so the search always goes at least that far, and 20 addresses further.

A Dojo can miss payments ([more](dojo-connection.md)). If its last used address comes before the one that the backup had reached, the app says
that it isn't sure of the balance and suggests another Dojo. It can't notice a coin that came after the backup was made and that the Dojo doesn't mention.

## The file

JSON with four fields: `format` is `phalanx-backup`, `version` is 1, and `key` and `backup` are each in the
[age](https://age-encryption.org/v1) format, as text.

- `key` holds a random age identity, locked with the password. This step is slow on purpose (scrypt, 2^17).
- `backup` holds the contents, which only that identity opens.

The phone keeps the identity's public half and the locked `key`. So it can write a new backup without the password, and can't open one.
Other age software opens the file as well, in the same two steps.

For each wallet, the contents have its public ID, the agreed terms, the share number and its 25 words, the wallet record, both descriptors, and the next
address numbers. Beside the wallets there are the member's name and payment code with its key, the people's names, and the chosen Dojo and Sorobans.
**The file is as secret as the share.** It never holds nonces, signing sessions, the signer's database or device keys.

A file that is changed, incomplete, from a newer version, or whose parts don't fit together is refused, and nothing is restored.

## Choices in the test app

- **It asks for a password.** In the finished wallet, the BIP39 passphrase opens the file. This app has no words or passphrase.
- **Saving is by hand**, through Android's file picker, so the owner decides where the file goes. The app reads it back and compares it before it calls it saved.
- The app says when a wallet isn't in the last saved backup, or when someone's phone was replaced since.
- Restoring only works in an app without wallets, so it can't overwrite anything.
- The payment history isn't in the file. Coins and balance come from the Dojo.
- Everyone needs test app 0.5. An older one doesn't show the request to accept a phone. Wallets made with 0.4 can be backed up after installing 0.5 over it.

## How it was tested

| What | Where |
|---|---|
| The file: wrong passwords, damage, newer versions, a file written by other age software | `backup_file.rs`, `BackupTest` |
| Shares: one member returns, enough members return when all phones are lost | `replace.rs` |
| One phone is lost and comes back, a Dojo misses its coins, then all three are lost and two come back and pay, in the app's own code | `ThreePhonesTest` |
| A wallet from files written by the code of 0.4 pays, is backed up, and one member comes back and pays | Once by hand, 2026-12-29, with the desktop's stand-in for the Keystore |
| The JavaScript age library opens a file written by the app | Once by hand, 2026-12-29 |

## Not done yet

- A try on real phones, or with a real testnet Dojo.
- A new file after each change without being asked, and a reminder of how old the last one is.
- Personal accounts and the PayNym in the same file.
- Switching off a lost phone's share, which takes a new wallet.
- An independent review.
