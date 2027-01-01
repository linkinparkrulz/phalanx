# Paying from a shared wallet

`features/proposals` pays from a wallet that several phones hold together, on Testnet4 only. One member proposes, enough others approve,
and the first member's phone sends the signed transaction. The signing library checks and signs, [the messages](messaging.md) carry its letters,
and [a Dojo](dojo-connection.md) finds coins and sends. The messages and the Dojo don't know of each other: each member may use a
Dojo of their own, and change it at any time.

## The steps

1. **Finding the coins.** The app asks the Dojo about the wallet's addresses, receiving and change, until 20 in a row were never used.
   If the Dojo leaves an address unanswered, nothing is shown: a missing coin would look like a smaller balance.
   The same answer lists the transactions, which the app adds up for the whole wallet into its history. A Dojo lists a limited number
   for each question. If some are missing, the app says so, and the balance doesn't depend on them.
   A Dojo that misses a newer payment to an address it already knows gives no sign of it, so the balance can still be too small.
   Another Dojo can show the rest. The app does warn if a Dojo doesn't get as far as the last address that [a backup](backup.md) says was used.
2. **Choosing.** Largest coins first, at most 30. Confirmed coins count, and change from the wallet's own payments. Coins in an open
   proposal are left alone.
3. **Checking.** The library works out the exact fee and change. The member sees them, the address and who will sign, before
   anybody else hears of it.
4. **Proposing** approves it for the one who proposes. A letter goes to the chosen signers. Others aren't told: in a 2 of 3 wallet, the
   third member first sees the payment on the network.
5. **Approving.** Each signer's own library checks the proposal: that the coins and the change belong to this wallet, and what goes where. Nothing is
   signed before that person approves. One refusal ends it.
6. **Sending.** The one who proposed collects the signatures and checks the finished transaction. Their app then sends it by itself, and
   tries again on request. It then tells the others the transaction's ID.

## What a dishonest party can do

- **A Dojo** can invent or hide coins, suggest a bad fee, or not send. It can't cause a loss through a wrong amount, because a Taproot
  signature covers the amounts and scripts of all coins. A signature for an invented coin is worthless. The fee is shown before
  approval, with a warning above a tenth of the payment and a limit of 1,000 sats per vByte. The Dojo sees all addresses of the wallet.
- **A Soroban** can drop or delay letters. It can't read or change them.
- **A member** can propose anything, and can say that a payment was sent when it wasn't. The app says who claims it. They can
  hold a signed transaction back and send it later: **an approval can't be taken back.** Change to an address far beyond the known ones, which a
  restored wallet might not find, gets a warning. So does an output that has no address.

## Wallets from test app 0.2

They work in 0.3 after installing it over the old one: neither the vault nor the saved session changed its format. Test app 0.4 adds [a wallet's Soroban](messaging.md#which-soroban) to it. Every phone that pays needs 0.3.
Going back to 0.2 isn't supported.

## How it was tested

| What | Where |
|---|---|
| Proposing, approving, refusing, cancelling, loss and restarts, wrong or missing answers from a Dojo, with real shares | `SharedPaymentsTest` |
| Three members pay with real signatures, accepted by Bitcoin Core through a real Dojo over a private Tor network | `LocalDojoPaymentTest`, see [the Dojo test](../infrastructure/dojo-test/README.md) |
| A finished wallet saved by the older version carries letters, also much later | `CollaborationManagerTest` |
| Files written by the code of 0.2 open in 0.3, and that wallet pays | Once by hand, 2026-12-28, with the desktop's stand-in for the Keystore |
| The whole way through the app's own code, with a Dojo that is off at first | `ThreePhonesTest` |

## Not done yet

- A payment between separate phones. One on the real testnet has worked, with all three apps on one phone.
- A PIN or fingerprint before approving.
- Raising the fee of a payment that is stuck.
- Several payees in one payment, choosing coins, labels, and sending everything.
- An independent review.
