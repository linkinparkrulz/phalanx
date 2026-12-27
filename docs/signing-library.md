# The signing library

`rust/signer` holds one member's share of one wallet, called a vault. The cryptography is
[Frostsnap](https://github.com/frostsnap/frostsnap)'s software library at a fixed revision. This code
adds what Frostsnap leaves to its hardware and app: storage, message delivery, checks between members
and recovery. **It hasn't had an independent review.** Mainnet isn't in its list of networks, so it can't
make a mainnet wallet.

## One vault

- Every wallet gets its own device key, its own database and its own Keystore keys.
- Every phone has both of Frostsnap's roles: a signer that holds the share, and a coordinator that
  proposes and collects. After setup no member is special.
- The database is SQLCipher. Its key is in a small file, the seal, which a Keystore key encrypts.

## Why old copies don't open

FROST uses each secret nonce once. Signing twice with one nonce gives the key share away, and a restored
backup brings used nonces back. So:

1. When a signature uses nonces, the library saves the new state with a number one higher.
2. It writes a new seal with that number under a **new** Keystore key, and destroys the old key.
3. Only then can the signature leave the library.

An older copy of the files needs a key that no longer exists, so it reports `OldCopy` and stays closed. A
new seal with an old database is refused by its number. After a crash between steps 1 and 2 the next start
finishes step 2. The files are also in Android's no-backup folder, and the app excludes everything from
backup and device transfer.

This doesn't cover someone with root who rolls back the whole phone, including the Keystore's own
storage. It also relies on the Keystore really deleting a key when it says so.

## Messages

The library turns everything it wants to say to a member into a letter (`letterFor`), and takes theirs
(`receive`). Letters may get lost, repeated or reordered: each contains everything not yet acknowledged.

**Letters must travel over a channel that encrypts them and proves who sent them.** The library only
checks that the sender is the member named in the wallet's plan.

During setup each member vouches for their own key and for the setup they saw. The members then compare a
short code. A wallet is ready only after everyone saved a share and exchanged the nonces for later signing.

## Backup and recovery

A backup is 25 words and a share number. A threshold of members can rebuild the wallet from their words on
new phones, with the same addresses. Restored app files are never used.

## Not done yet

- Replacing one lost phone while the others keep theirs. Today a recovery makes new vaults for everyone
  who takes part.
- Asking for the phone's PIN or fingerprint before signing.
- Shrinking the saved history, which grows with every payment.
- Payments with a lock time are refused.
- Raising the limits: up to 30 coins in a payment, and three open proposals per member.
