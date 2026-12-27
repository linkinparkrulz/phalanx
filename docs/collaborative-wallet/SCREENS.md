**Screen specifications — wallet-first navigation**

Use a compact app bar: the logo opens the menu, the title gives the wallet context, and the connection icon opens Network. Avoid showing every indicator at once. Expose secondary destinations through the menu.

The demo app predates this version. Its welcome, overview and backup screens still follow version 0.1.0.

## 1. Welcome and onboarding

Show the logo, **PHALANX** and the line *Collective defence. Individual sovereignty.* No carousel. Offer three choices, with network configuration as a secondary action:

- **Create a wallet:** a new Bitcoin wallet with recovery words and a BIP39 passphrase rolled with dice.
- **Restore a wallet:** from recovery words, an Ashigaru backup, a Samourai backup or a Phalanx backup.
- **Restore collaborative participation:** from collaborative recovery material, where available, without a personal wallet backup.

| Path | Steps |
|---|---|
| Create | Secure the app, show and verify recovery words, roll a passphrase, choose Dojo Bay or a personal Dojo, claim a PayNym, open the overview |
| Recovery words | Secure the app, enter words and the passphrase if there is one, adjust account discovery if needed, choose a Dojo, find accounts and the existing PayNym |
| Encrypted backup | Secure the app, pick the file, enter its credentials, show the detected format, version, network and accounts, confirm, choose a Dojo, find accounts and the existing PayNym, offer a Phalanx backup |

**Rolling a passphrase**

1. Explain a passphrase, not a password: several words, best chosen with dice. Say that it also opens the backup. Ask whether the user has dice.
2. With dice, use one screen per word: "Word 3", five dice filled by tapping pictures of the six faces, which move on by themselves and can be tapped to correct, the matching word as soon as all five are filled, and the bits each word adds. Do not use a keyboard here, so no keyboard app sees the rolls.
3. After six words, review each word beside pictures of its five dice, the joined passphrase, total bits and the master fingerprint. Offer **Add another word**.
4. Ask the user to write down the passphrase and fingerprint, including the dashes. Creating the wallet stays off until they confirm they have.
5. Without dice, offer to stop and come back, or to type a passphrase twice. Show the fingerprint and a warning if it looks weak.

Claiming a PayNym can wait. Say what each choice will not restore, especially that recovery words do not restore collaborative signing. Show unsupported accounts by name and explain that Phalanx keeps their data but cannot spend from them. Offer Ashigaru and Samourai backups only for the [versions listed](ACCOUNTS.md), and explain that the file opens with the wallet's BIP39 passphrase. Until the independent review, warn against entering real wallets.

## 2. Account overview

Show Personal and Collaborative sections in compact rows: name, balance, policy, sync and pending status. Collaborative rows add members' pepehashes. The headline balance is the personal spendable total. Give the collaborative total separately and never add the two. Show Taproot when the user turns it on or it has funds, and Legacy and Nested SegWit only when funded.

Allow create, join, restore, rename and reorder. Show a notice when a new backup is required. Suggested preview data:

| Account | BTC | Policy |
|---|---|---|
| Deposit | 0.01450000 | Native SegWit |
| Taproot | 0.00350000 | Single signature |
| Family Vault | 0.35000000 | 2-of-3 |
| Business Treasury | 1.25000000 | 3-of-5 |

## 3. Individual account

Prioritize name, available and pending balance, and history, with Receive, History and Send in the bottom bar.

- **Collaborative:** also show the signing threshold, participant status and pending proposals. Put coin control, membership, public details and backup status in secondary views.
- **Personal:** show the account type. There are no participants, thresholds or proposals. Put coin control, public details and backup status in secondary views.

## 4. History and details

Compact rows: direction, label, timestamp, amount, confirmation and collaboration status. Incoming may be muted green; outgoing neutral white. Reserve red for errors. Details show transaction ID, inputs, outputs, owned change, miner fee, rate, size, confirmations, block height, labels and broadcast status.

## 5. Receive

High-contrast QR on a light background, full monospace address, account name and type, index, verification, copy/share, optional amount and label. Discourage reuse. Collaborative wallets require completed setup and backup readiness. Personal accounts default to Native SegWit; do not promote Taproot. Mock builds must not display payable addresses or functional payment QRs.

## 6. Send

Recipient and scanner, amount, BTC/sats, available funds, estimated or custom fee rate, coin control, label, recipient and change review. In a collaborative wallet the primary action is **Create proposal**. In a personal account it is **Review and send**, followed by explicit confirmation of the exact transaction. Never mix coins from different accounts. Do not report payment as sent before broadcast.

## 7. Coin control

Select, label, inspect origins, view confirmations and addresses, filter amounts and confirmation state, show proposal reservations and total selected. In collaborative wallets, local freezes are local preferences, not a restriction on other participants.

## 8. Wallet creation

1. Name the wallet locally.
2. Choose 2-of-2, 2-of-3 or 3-of-5. Explain who must approve.
3. Select verified contacts or exchange identities.
4. Review participants, threshold, network, identity verification and recovery requirements.
5. Show progress per participant, including offline, declined and waiting states.
6. Complete and verify required backup readiness.
7. Mark wallet ready only when setup checks pass.

## 9. Proposal review

Show initiator, wallet, full recipient, amount leaving the wallet, change, fee, rate, UTXOs, threshold, signing status and expiry/cancellation. Provide **Approve and participate**, Reject, Inspect transaction, View participants and Cancel where applicable. Review never signs. Distinguish approval, signature collection, finalization, broadcast and confirmation.

## 10. Activity

Group by Action required, In progress and Completed. Include invitations, setup issues, backup reminders, new or declined proposals, pending participation, broadcast and confirmation. Use a subtle badge elsewhere.

## 11. PayNyms

Personal identity, public payment code and QR, contacts, following/followers where supported, verification and shared wallets. The PayNym belongs to the personal wallet, not to a shared one. Contact actions: follow, pay, verify, create or join setup, view shared wallets, copy code, show QR, remove contact. Explain the notification transaction and its fee before a first payment. Shared custody never needs one. Contact removal does not revoke wallet membership.

Show each person's pepehash beside their name wherever people appear in a shared wallet: participants, invitations, setup, proposals and activity. The directory supplies it for the payment code. It helps people recognise each other, but only comparing the payment code verifies them.

## 12. Backup and recovery

Show what the last backup covers, when it was made and which wallets it misses. Create or update the `phalanx.txt` backup, check a backup, view recovery words, and offer separate recovery exports as an advanced option. Use the backup text in [Accounts, backup and recovery](ACCOUNTS.md). The wallet's BIP39 passphrase opens the file; ask for a backup password only when the wallet has none. When a **new backup is required**, say why. After restoring a share, explain that the lost phone's share still works.

## 13. Network and settings

Show Tor, selected Dojo, chain sync, block height, last sync, Soroban and directory availability. Allow pairing, switching, network tests, Tor restart, refresh and sanitized diagnostics. Switch between mainnet and testnet, and label testnet clearly everywhere, with tBTC and tsats as units. Expose security, recovery, global balance hiding, privacy, denominations, network and licenses in Settings. No device-management UI.

## Display rules and prototype acceptance

Store amounts as integer satoshis, never floating point. Default BTC with eight decimals; optional integer sats toggle. Fee rates in sat/vB, local timestamps, explicit confirmations. No default public explorer links or fiat quotes. Keep denomination toggling separate from balance hiding.

First APK: clickable mock navigation across all core screens and settings, clearly marked **Demo — no real funds**. Test with large type, small screens, offline states, multiple pending requests and hidden balances. Provide review screenshots before connecting live infrastructure.
