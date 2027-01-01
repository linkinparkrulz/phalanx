# The Dojo connection

`android/core/dojo` connects to a Dojo, its Soroban and Dojo Bay through Tor. `android/dojotest` is an app to try it with.
Testnet4 only, and no wallet keys anywhere in it.
Shared wallets use it to [find coins and send payments](payments.md).

## Where it comes from

These parts are adapted from Sentinel's Dojo connection, in
[sentinel-android-dojobay](https://github.com/tetragrammalol/sentinel-android-dojobay) (commit cd6d818), which is public domain
(Unlicense) and newer than [Sentinel-Watch-OSP/sentinel-android](https://github.com/Sentinel-Watch-OSP/sentinel-android):

| Here | From Sentinel | What changed |
|---|---|---|
| `TorSocks` | `TorIsolatedSocks` | Shorter |
| `Tor` | `SentinelTorManager` | No Android code. Restarts a stuck start the same way |
| `DojoBay`, `PaymentCode` | `DojoBaySignatures`, `DojoBayTrust`, `DojoBaySource` | Uses only the signed copy of a listing, so it needn't compare the unsigned one |
| `PayNym` | `PayNymLookup` | Keeps nothing itself. Can also search by name and claim: see [PayNyms](paynym.md) |
| `Pairing`, `Dojo` | Ideas only | Written for testnet4 and single addresses |

Signature checks and address handling use ACINQ's `bitcoin-kmp` instead of Sentinel's bundled bitcoinj. Tor 0.4.9.16 runs
inside the app, through `kmp-tor` and the same build of Tor that Sentinel uses.

## What it guarantees

- **Tor or nothing.** The only sockets it can open lead to Tor. There is no other server it falls back to, and it
  doesn't follow redirects. A failed request is repeated once, on new Tor circuits, to the same address.
- **Only onion addresses.** A Dojo on a home network or a normal website address is refused.
- **Separate circuits.** The Dojo, Soroban, Dojo Bay and PayNym each get their own, so Tor relays can't link them.
- **The network is proven first.** It asks the Dojo for testnet4's first block. No address or transaction is sent until the
  Dojo has it. Page names such as `/test/v2` prove nothing: older Dojos use them for testnet3.
- **Zero is never a guess.** While its index is starting or down, a Dojo reports a balance of 0 and no error. So a zero only
  counts if `/seen` also says that the address was never used. Otherwise the balance is "unknown".
- **Not every Dojo finds coins.** On 2026-12-28 all four testnet Dojos on Dojo Bay were at the newest block. At 21:00 UTC only one of them found payments
  that a public explorer showed, and at 21:20 only the other three did, one of them in part. That fits an index that comes and goes. `findsCoins` checks this
  with a stranger's old payment, and the messages test says which Dojos pass.
- **A Dojo can miss a newer payment without saying so.** On 2026-12-28 one testnet Dojo knew an address, but not its unspent coin with 7
  confirmations, which a public explorer showed. It had loaded the address earlier, missed the payment that spent the older
  coin, and still listed that coin. `/seen` only says whether an address was ever paid, so the app can't tell. The live test logs what differs.
- **A new payment is waited for.** A Dojo's index has a payment at once, but its wallet pages load it up to 2 seconds later. If `/seen` knows of a
  payment that `/wallet` doesn't, the app asks up to 3 more times before it says that the balance is unknown.
- **Payments before the first lookup.** A Dojo keeps a list of the transactions that it has checked, for 7 days. One that it checked before it heard of
  the address stays marked as nobody's, also when its block comes. If the first lookup finds it in the index, it only shows as confirmed up to 5 minutes
  late. If the first lookup comes in the same instant, before the index has it, the Dojo doesn't load it at all, and the app says that the balance is
  unknown and to choose another Dojo. Seen on 2026-12-30 with a local Dojo, and read in its `tracker/transactions-bundle.ts`. The app asks about 20
  addresses ahead, so this can only happen with a wallet that no phone has looked up yet.
- **Sending twice is safe.** If the connection breaks while sending, the app says that it doesn't know. The same
  transaction can be sent again.
- **Dojo Bay is checked.** Its known operator must have signed for the address, and each Dojo's owner for the pairing details.
- **The owner is the one who signed.** The signature proves a payment code. The app asks PayNym's onion service which name and
  picture go with that code, so those are only as good as PayNym. The Dojo's own name, country and state aren't signed, and the
  app points out a name that two owners use. Without an answer from PayNym it shows a grey outline and the code.

## What to know about Soroban

A Dojo tells its users where its Soroban is, unless its owner turned that off.

- **On testnet, Dojos are islands.** Sorobans are built to pass notes on to each other, and two local ones do. But on
  2026-12-27 the three testnet Dojos on Dojo Bay that share theirs each listed only themselves, and a note left on one didn't
  show up on the others within 6 minutes, with resending. Mainnet hasn't been tried.
- **So members should agree on one Soroban.** A phone can reach any Soroban through Tor, whichever Dojo it uses for its own
  payments. The invitation to a shared wallet names the one where its members meet: see [which Soroban](messaging.md#which-soroban).
- **"Success" doesn't mean delivered.** A Soroban that has lost its connection to the others accepts notes that nobody else
  will see. The setup and signing messages therefore need numbers, confirmations and resending.
- **Notes disappear** after 1 to 5 minutes, and anyone who knows a board's name can read or delete them.
- The list of Sorobans includes the Dojo's own under another address, and leaves out the `/rpc` page. `checkReach` allows for both.

## Privacy

The Dojo's owner sees every address that is looked up, and when. That is true of any server a wallet asks. Using your own
Dojo avoids it. The API key is encrypted on the phone with a key that can't leave it, and isn't backed up.

## Not done yet

- Pairing by QR code.
- Dojo Bay's signatures carry no date, so it could still show details that an owner has replaced.
- An independent review.
