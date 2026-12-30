# PayNyms

A PayNym is an entry in the public directory at paynym.rs: a name and a picture (a pepehash) for a payment code. Ashigaru uses the same directory.
The messages test shows them for everyone in a shared wallet, can claim one for its own test identity, can add a person by name, and can follow others.

`core/dojo/PayNym` talks to the directory. `messagingtest` decides when, and keeps the answers.

| What | Request to the directory |
|---|---|
| Name of a code, or code of a name | `POST /api/v1/nym?compact=true` with `nym` |
| Picture | `GET /<code>/avatar`, or `/preview/<code>` for a code that isn't listed |
| Claim | `POST /api/v1/create`, then `/claim` with a signature over the token that came back. If that token is refused, one more try with a new one from `/token` |
| Whom a PayNym follows | `POST /api/v1/nym`, without `compact` |
| Follow, unfollow | `/token`, then `/follow` or `/unfollow` with `target` and a signature over the token. Then the list again, which decides whether it worked |

The steps follow Ashigaru Mobile 1.2.0 and Jordan's [ashigaru-desktop](https://github.com/linkinparkrulz/ashigaru-desktop).

## What it guarantees

- **Only through Tor**, to the directory's onion address, like everything else here.
- **Nothing is claimed without a tap and a confirmation.** An entry is public and this app can't remove it. Ashigaru lists each new wallet by itself,
  but test identities are thrown away.
- **Following is confirmed too**, because anyone can see who follows whom. Unfollowing takes one tap. Adding a person on this phone tells the directory nothing about it.
- **Only claimed names are shown.** Anyone can list somebody else's code, but claiming takes its key.
- **Only a plain token is signed.** The same key signs logins elsewhere and Dojo Bay listings. A token with anything but letters, digits and
  `. _ ~ + / = -` is refused, so a dishonest directory can't get one of those signed.
- **A plus sign means the directory.** Names that people choose for themselves can't start with one, neither in this app nor on a card.
- **No made-up pictures.** Until there is an answer, the app shows a grey outline.

## Following

The start page lists everyone under "PayNyms": those added on this phone, and those that the claimed PayNym follows. Both can be invited to a shared wallet.
Someone in both lists shows up once, with the name and Soroban from their card. The followed list comes from the directory each time the app is opened, and is
kept for when it can't be reached. It isn't in the backup. The first 50 followed people get a picture.

A PayNym can hold its code in a second form that says that its wallet takes segwit payments. The app always uses the plain form, so that one person never counts as two.

## What it doesn't

- **The directory isn't proof.** It could give a wrong code for a name. After searching for someone, the app shows the whole payment code to compare.
  The code that everyone compares by voice before a wallet is finished also catches it: the right person's phone wouldn't show that wallet.
- **It learns which codes are looked up.** Each question goes through Tor on its own, but they come one after the other, so the directory
  could guess that these people belong together. So answers are kept, encrypted, and someone with a name and a picture isn't looked up again.
- **It doesn't know anyone's Soroban.** A person added by name gets an invitation only if they use the same Soroban as the inviter, or once their card was added. The app says so.
- **It doesn't say which network a code is for**, and mixes testnet and mainnet.

People without a claimed name are looked up once each time the app is opened. If the directory doesn't answer, the app tries again after 5 seconds, and
then up to 10 minutes apart. Names and pictures aren't in the backup, because they can be looked up again. The claim itself belongs to the payment
code, so it comes back with the identity.

## How it was tested

| What | Where |
|---|---|
| Requests, wrong answers, a refused token, tokens that aren't plain | `PayNymTest`, against a stand-in for the directory |
| Claiming, following, finding and inviting by name, a directory that is down, what is kept | `ThreePhonesTest`, which checks the signature |
| Names, pictures and searching on the real directory | `aRealTestnetDojoAnswers`, in the workflow "Real testnet Dojo" |

**Claiming and following on the real directory haven't been tried by a test**, because that would leave a public entry for good each time.

## Not done yet

- Showing who follows you.
- Payments to a PayNym. The segwit form of the code, which tells others that a wallet can take them, isn't listed for that reason.
- A meeting place that needs no card, so that a name is enough for an invitation.
