# Messages between phones

People who share a wallet have to agree on it, and later on every payment, from different phones. This is the part that carries
those messages: for making a shared wallet on Testnet4, from the invitation until everybody has the same wallet, and then for
[paying from it](payments.md).

```
app, messagingtest       screens
features/phone           one person's phone: Tor, storage, shared pages
features/walletcreation  makes the wallet: carries letters between a session and the signing library
features/proposals       pays from the wallet: the same letters, and coins from a Dojo
core/collaboration       Yumitori's own protocol and sessions. Plain Kotlin, knows nothing of Soroban, Tor or Android
infrastructure/soroban   carries its messages through a Soroban
infrastructure/ashigaru-client   Ashigaru's encryption, message format and server calls, unchanged
```

`CollaborationTransport` is the line between `core/collaboration` and `infrastructure/soroban`. Tests use an in-memory one that loses, repeats and
reorders messages on purpose.

## What is Ashigaru's and what is ours

In Ashigaru Mobile 1.2.0, a Cahoots step becomes a plain Soroban message below `RpcDialog` and `SorobanMeetingService`.
Everything above that names Cahoots types, allows two people and waits at most two minutes, so it isn't used. Used unchanged:

- `RpcClient.directoryValues`, `directoryAdd` and `directoryRemove`: read, post and delete on a Soroban
- `SorobanEncrypter` and `Bip47EncrypterImpl`: encrypt between two payment codes
- `SorobanMessageWithSender`: an invitation with the sender's code beside it
- `PaymentCode`, `BIP47Wallet`, `HD_WalletFactoryGeneric`: the identity

Ashigaru's wrapper `AbstractSorobanEndpoint` isn't used, because it writes readable messages to the log. Where the code comes from,
how it was checked and what its license means: [its README](../android/infrastructure/ashigaru-client/README.md).

## How a message travels

A Soroban is a set of boards with notes. A message goes to one of two kinds of board:

| Board | Name | Who can see what |
|---|---|---|
| Someone's inbox, for invitations | SHA-256 of `phalanx/1/<network>/inbox/<payment code>` | Anyone who knows the code can look. The **sender's payment code is readable** |
| One for each person in a session | SHA-256 of `phalanx/1/<network>/session/<session ID>/<payment code>` | Only members know the ID. Nothing readable |

What is encrypted holds the sender, the recipient, the session, a message ID and the content. The names are checked after decrypting,
because Ashigaru's key is the same in both directions: without them, a Soroban could send you your own message back as the other
person's answer. A note that was altered, moved to another board, or sent by an outsider is ignored.

The content is JSON with `protocol`, `version`, `type`, `network` and `payload`. Version 2 has these types: `INVITATION`,
`INVITATION_ACCEPTED`, `INVITATION_DECLINED`, `SESSION_CANCELLED`, `WALLET_SETUP`, `WALLET_READY`, `SIGNING`, `TRANSACTION_BROADCAST`, `ERROR`, `ACKNOWLEDGEMENT`. Reserved, not
written yet: `SESSION_EXPIRED`, `TRANSACTION_PROPOSAL`, `PROPOSAL_ACCEPTED`, `PROPOSAL_REJECTED`, `TRANSACTION_FINALIZED`. Proposals and
answers are inside the signing library's letters. An unknown type or version is ignored and not confirmed.
Test app 0.2 doesn't know the two payment types. It can still make a wallet together with 0.3, but not pay from it.
In version 1, `WALLET_READY` only meant that everybody had accepted, so test apps 0.1 and 0.2 can't share a session.

## Sessions

1. Alice sends the terms to each person: name, sizes, everyone's payment codes, network and end time.
2. Whoever accepts tells **everyone**, with a hash of the terms they saw. A different hash stops the session on every phone, so a
   dishonest inviter can't show two people different wallets.
3. Each phone that has seen everybody accept makes a key for this wallet and sends it to everyone. The phones then make the wallet.
4. A phone whose wallet is finished says so, with a hash of the wallet's public descriptors. The session is complete once everybody
   has sent the same hash. Only then does the app show an address.

| State | Meaning on this phone |
|---|---|
| `INVITING` | The Soroban hasn't taken all invitations yet |
| `AWAITING_REVIEW` | Invited, and not answered yet |
| `AWAITING_PARTICIPANTS` | Accepted, and waiting for others |
| `IN_PROGRESS` | Everyone accepted, and the phones are making the wallet |
| `COMPLETED` | Everybody has the same wallet. Its messages stay open for payments, until its owner deletes it |
| `DECLINED`, `CANCELLED`, `EXPIRED`, `FAILED` | Over |

- **Sent isn't delivered.** The Soroban's "success" changes nothing on screen about a person. Only their own message does.
- Each message is saved before it is sent, and sent again after 30, 60 and then every 90 seconds until it is confirmed.
- What arrives is saved before it is confirmed or deleted. A repeated message is confirmed again and otherwise ignored.
- Sessions are kept apart by their ID, on their own boards. The order of messages doesn't matter.
- A session ends after 30 minutes unless it is set otherwise, with 24 hours at most. Later messages are ignored,
  except those for payments from a finished wallet.
- After people have compared the code, the phones get 24 hours more to finish. One that is ready keeps going until everybody is.
- After a phone has said that its wallet is ready it can't cancel, because others may already use the wallet. Its share then stays,
  whatever others say, until its owner deletes it. In any other session that ends early, the unfinished share is deleted.
- At most 20 unanswered invitations are kept, since anyone who knows a payment code can send one.

## Making the wallet

The cryptography is all in [the signing library](signing-library.md). `WalletCreator` only gives it a plan and carries its letters.

- **Nobody hands out the plan.** Each phone writes it from the terms that everyone accepted and the keys that everyone sent directly. The
  libraries compare their plans before anyone sees a code, so someone who tells two people different keys is noticed.
- A letter to someone holds everything they haven't answered yet, so a new one replaces one that is still waiting. Letters were at most
  6 kB, and go in `WALLET_SETUP` messages.
- An arrived letter is saved with the session until the library has taken it. If the app stops in between, the library gets it twice
  and ignores the second.
- **People compare a code** outside the app before the wallet is finished. It would differ if someone had swapped the cards
  that people sent each other at the start. The app can't check that people really did it.
- Key generation is only in memory. **If an app closes before its share is saved, the setup ends for everyone** and needs a new invitation.
  After that, a restart doesn't matter. So the app keeps running with a notification while it listens.

The session's file and the letters in it are encrypted with a Keystore key. Shares are only in the signing library's own storage.

## Coming back on a new phone

A member who [restored a backup](backup.md) has a new device key, and tells the others in a `PHONE` message. It names the wallet and the new key. The
answer names the key that was accepted. Nothing changes until the other member has compared a code and accepted. Until then the two phones send each other no wallet or
payment letters, because the signing library would refuse them. Test apps before 0.5 ignore these messages.

## Which Soroban

The testnet Dojos' Sorobans don't pass notes on to each other ([more](dojo-connection.md)), so everybody in a session has to use the same one.
Ashigaru's online Cahoots always uses one fixed address for this. Here, people only connect to a Dojo, and the rest follows:

1. **Connecting to a Dojo is the first step in the app.** It also chooses your Soroban: the Dojo's own if it shares one that works.
   Otherwise the app takes the first one on Dojo Bay that answers, and says that it isn't your Dojo's. On 2026-12-28 there were
   times when the only testnet Dojo that found coins shared none. A Dojo that can't find coins right now can be chosen for its Soroban.
2. **Your card names your Soroban**, and that is where you look for invitations. An invitation is left there, wherever its sender's is.
3. **The invitation names the inviter's Soroban**, and all other messages of that wallet go through it. A phone listens at every
   Soroban that it needs, at the same time, so people with different Dojos can share a wallet.

### Inviting someone whose Soroban isn't known

A [PayNym](paynym.md) doesn't say which Soroban its owner uses. Only their card does. So, without a card:

1. **The inviter leaves the invitation at every Soroban that a testnet Dojo on Dojo Bay shares**, besides their own. It is the same message
   everywhere, so the other phone shows it once. As soon as that phone confirms it, it isn't sent anywhere any more. Until then, the app
   asks Dojo Bay again every 5 minutes.
2. **Every phone looks at one of them.** Usually its own Dojo's Soroban is on Dojo Bay. If none of those where it looks is, the app also looks at one from
   there, chosen at random. "My card" names it. The app checks this each time it is opened, and when that Soroban stops answering.

Everything after the invitation goes through the inviter's Soroban, as always. Apps from 0.4 to 0.7 can be invited like this too, but only if their own
Soroban is on Dojo Bay. If Dojo Bay can't be reached, the invitation only waits at the inviter's Soroban, and the app keeps trying.

**The price is privacy.** An invitation has the sender's payment code on it, readable, and the board's name tells anyone who knows the other
person's code whom it is for. With a card, one Soroban sees that. Without one, all of them do. The app says so before the wallet is created.

### If something changes

A wallet doesn't depend on anyone's choice of Dojo. Changing the Dojo changes your card and your new wallets, and the app keeps looking for
invitations at the last three Sorobans, for people who still have an old card. If a wallet's Soroban is gone for good, its
members can choose another one on the wallet's page, but **everyone has to choose the same one**.

The Dojo and the Soroban stay separate in the code: `core/collaboration` only knows a relay's address, as text. Any Soroban with an onion
address can be chosen by hand. The app has no built-in one, and Ashigaru's public Soroban isn't used for tests.

The relay isn't part of the hash of the terms. An inviter who names different ones to different people only gets phones that never hear
from each other, and an older app can still take part if it uses the same Soroban. Test apps before 0.4 know one Soroban for
everything. Wallets made with them stay on the one that was chosen when 0.4 was first opened.

## Listening

The app listens by itself from the moment it is connected to a Dojo, and again each time it is opened. Its owner can switch that off,
and it then stays off. If Tor doesn't connect, it tries again after 5 seconds, and then up to a minute apart. It only says something when messages
don't get through. A notification keeps it running behind other apps. **Swiping the app away or restarting the phone ends it** until the app is opened.

A phone that was closed gets what it missed within about 90 seconds of being opened, because the senders repeat it. **The sender's app has to
be open too**, since a Soroban forgets notes within minutes. There is no push service.

## What Soroban does and doesn't do

Read in and tried on version 0.4.2 (commit e1b826e):

- A note stays 3 minutes in the "normal" mode that is used here. 1 and 5 minutes exist, and Ashigaru's Cahoots uses 15 seconds.
- So **both phones have to be online within the same few minutes**, with the app open. A phone that comes later still gets the message, if the
  sender's app is open to send it again. There is no push service.
- There are no accounts. Whoever knows a board's name can read it, post to it and delete from it.
- No limit on a note's size was found (2 MB was accepted). This code refuses notes above 256 KB and content above 64 KB. The server
  keeps at most 100,000 entries.
- It ends itself after 15 minutes without hearing from any other Soroban, so a lone one needs restarting.
- In its debug mode it logs the notes, still encrypted.

## What a dishonest Soroban can do

It can't read, forge or alter messages. It **can** see who invites whom, when and how often phones ask, and which boards belong to
one connection. It can drop or delay everything, which looks the same as a person who doesn't answer. Someone who knows your payment
code can delete notes from your inbox or fill it. They can also invite you to a wallet on a Soroban of their own, which your phone then asks
for messages through Tor until the invitation ends.

Still open before this can be used for real money: an independent review, forward secrecy (whoever gets a payment code's key can read notes
that somebody recorded), and what happens when a phone's clock is wrong by more than 10 minutes.

## How it was tested

| What | Where |
|---|---|
| All online, one offline, declining, repeated, out of order, lost connection, restart, different terms, two sessions at once, too late | `CollaborationManagerTest`, with 25 random patterns of loss |
| Altered, returned, moved and outsiders' notes | `AshigaruSorobanTransportTest` |
| Real wallets of every size, a restart before and after the shares are saved, a wrong code, different keys for different people | `WalletCreatorTest` |
| Three programs make a wallet through a real Soroban server, one killed and restarted | `infrastructure/soroban-test/test.sh` |
| Three identities make a wallet in the app's own code, on a desktop and on Android 8 and 15 | `ThreePhonesTest` |
| Inviting without a card, across Sorobans that share nothing, also while Dojo Bay is down | `ThreePhonesTest`, `CollaborationManagerTest` |
| The same between two real testnet Dojos' Sorobans, if two are up | `PhoneTest`, in the workflow "Real testnet Dojo" |
| Three identities make a wallet over Tor, after connecting to a real testnet Dojo, from an emulator | `PhoneTest`, in the workflow "Real testnet Dojo". Dojos can be down |

Ashigaru's code asks for BouncyCastle by name, and Android has a cut-down one under the same name. `PayNymIdentity` replaces it for this app.

## Not done yet

- Wallet creation on three separate phones. It has worked with all three apps on one.
- Telling the others in a wallet by itself that its Soroban has to change.
- Cards as QR codes.
