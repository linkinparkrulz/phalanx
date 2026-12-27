**Screen specifications — wallet-first navigation**

Use a compact app bar with wallet context, navigation, balance visibility and contextual status. Avoid showing every indicator at once. Expose secondary destinations through a drawer or menu. Network status opens diagnostics. Final navigation mechanics depend on the Sentinel reference review.

## 1. Welcome and onboarding

Show original logo, brief description, create identity, restore identity, restore collaborative participation and network configuration. No carousel. Secure the app, establish or restore identity, verify backup, select Dojo Bay or pair a personal Dojo, configure PayNym, then create or join. Clearly distinguish identity restoration from wallet share restoration.

## 2. Wallet overview

Aggregate balance, compact named wallet rows, individual balances, threshold, participant count, sync and pending status. Allow create, join, restore, rename, reorder and global balance hiding. Suggested preview data:

| Wallet | BTC | Threshold |
|---|---|---|
| Family Savings | 0.12840000 | 2-of-3 |
| Business Treasury | 0.45210000 | 3-of-5 |
| Joint Account | 0.02250000 | 2-of-2 |

## 3. Individual wallet

Prioritize name, available and pending balance, signing threshold, participant status, Receive and Send, pending proposals and history. Put coin control, membership, public details and backup status in secondary views.

## 4. History and details

Compact rows: direction, label, timestamp, amount, confirmation and collaboration status. Incoming may be muted green; outgoing neutral white. Reserve red for errors. Details show transaction ID, inputs, outputs, owned change, miner fee, rate, size, confirmations, block height, labels and broadcast status.

## 5. Receive

High-contrast QR on a light background, full monospace P2TR address, wallet name, index, verification, copy/share, optional amount and label. Discourage reuse. Require completed setup and backup readiness. Mock builds must not display payable addresses or functional payment QRs.

## 6. Send

Recipient and scanner, amount, BTC/sats, available funds, estimated or custom fee rate, coin control, label, recipient and change review. Primary action: **Create proposal**. Do not report payment as sent before broadcast.

## 7. Coin control

Select, label, inspect origins, view confirmations and addresses, filter amounts and confirmation state, show proposal reservations and total selected. Local freezes are local preferences, not a restriction on other participants.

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

Personal identity, public payment code and QR, contacts, following/followers where supported, verification and shared wallets. Contact actions: verify, create or join setup, view shared wallets, copy code, show QR, remove contact. Contact removal does not revoke wallet membership.

Show each person's pepehash beside their name wherever people appear in a shared wallet: participants, invitations, setup, proposals and activity. The directory supplies it for the payment code. It helps people recognise each other, but only comparing the payment code verifies them.

## 12. Network and settings

Show Tor, selected Dojo, chain sync, block height, last sync, Soroban and directory availability. Allow pairing, switching, network tests, Tor restart, refresh and sanitized diagnostics. Expose security, recovery, privacy, denominations, network and licenses in Settings. No device-management UI.

## Display rules and prototype acceptance

Store amounts as integer satoshis, never floating point. Default BTC with eight decimals; optional integer sats toggle. Fee rates in sat/vB, local timestamps, explicit confirmations. No default public explorer links or fiat quotes. Keep denomination toggling separate from balance hiding.

First APK: clickable mock navigation across all core screens and settings, clearly marked **Demo — no real funds**. Test with large type, small screens, offline states, multiple pending requests and hidden balances. Provide review screenshots before connecting live infrastructure.
