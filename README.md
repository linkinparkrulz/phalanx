# Yumitori

A planned Android Bitcoin wallet: a personal wallet and PayNym, with shared 2-of-2, 2-of-3 or 3-of-5
accounts beside it, using FROST and Taproot. The plan is in [docs/collaborative-wallet](docs/collaborative-wallet/README.md).

The app was called Phalanx until version 0.10.0. The code, app IDs, Keystore key names, backup marker and message tags still
say `phalanx`. **Don't rename those:** phones with a wallet would lose access to their shares, reject their backups or stop
finding each other.

**Nothing here is for real Bitcoin yet.** There is one app, and four smaller ones that show or test a part of it:

- **Yumitori Testnet** is the app itself, on Testnet4 only. You connect to a Dojo, claim a PayNym, make a shared wallet with
  people you follow, receive, approve and send testnet coins, and back up and restore your part. A PIN can lock it, and it scans QR codes.
  Personal accounts from recovery words aren't in it yet. Only use testnet coins that you can lose.
- **Yumitori Demo** shows every planned screen with sample data. It has no keys and no signing.
- **Yumitori Signing Test** has the real signing library and secure storage, with a practice wallet whose
  members all live on one phone. It can't see or send coins, so never pay to its addresses.
- **Yumitori Dojo Test** connects to a real testnet Dojo through Tor. It looks up addresses and sends transactions
  that another wallet signed. It has no wallet keys.
- **Yumitori Messages Test** does the same as Yumitori Testnet on plain pages. The two can share a wallet, and each opens the
  other's backups.

The demo and the signing test have no network permission, and the Dojo test has no wallet keys. Never type real recovery words or mainnet credentials into them.

## How it fits together

Leaving aside the different address prefix (shared accounts use Taproot, so `bc1p`), Yumitori is an exercise in showing
how robust an ecosystem already exists. This is how the finished wallet should work, and how far each step is:

| Step | Today |
|---|---|
| **Start.** Import your wallet from Ashigaru or Samourai, or create a new one. Either way you have a PayNym, your BIP47 payment code. | Sample screens in the demo |
| **Connect.** No node? Pick a Dojo from Dojo Bay. It gives you wallet data, and usually a Soroban to send messages through. | Works on testnet |
| **Invite.** Share your PayNym with the people you want in a collaborative wallet. | Works on testnet, with a payment code that the app makes |
| **Create.** Your phones pass encrypted messages through one Soroban, over Tor, and build the wallet together. Everyone keeps their own key share, and the full key never exists in one place. | Works on testnet |

So you get to use cool tech (FROST) by harnessing all of the other things we contribute to. If you have heard of FROST
but never used Ashigaru, Sentinel or Dojo, this is a touch point with everything we are building.

What each project brings:

- **[Frostsnap](https://github.com/frostsnap/frostsnap)**: the FROST library that makes the key shares and signs with them
- **Ashigaru**: the BIP47 and Soroban client code, used unchanged
- **[Sentinel](https://github.com/tetragrammalol/sentinel-android-dojobay)**: the Tor, Dojo Bay and PayNym lookup code this was adapted from, and the look of the app
- **Dojo**: the server that looks up addresses and sends transactions
- **Dojo Bay**: the public list of Dojos that people share
- **Soroban**: carries the encrypted messages between phones
- **[paynym.rs](https://paynym.rs)**: names and pictures for payment codes. See [how it is used](docs/paynym.md)
- **bip47db**: a possible addition later

None of this has been independently reviewed.

## Try it

You need JDK 21, the Android SDK (platform 37.1), its NDK 28.2.13676358, and
[rustup](https://rustup.rs). Gradle builds the Rust library itself, on Linux or macOS.

```sh
cd android
./gradlew :app:installDebug           # Yumitori Testnet. Add -Pperson=Alice for a copy of its own with that name
./gradlew :demo:installDebug          # the demo
./gradlew :signingtest:installDebug   # the signing test
./gradlew :dojotest:installDebug      # the Dojo test
./gradlew :messagingtest:installDebug # the messages test. It takes -Pperson too
```

The demo's first screen has the real choices: create a wallet, restore one, or restore your part in a shared
account. All of them end in sample accounts, and nothing accepts real words, passphrases or files. To skip
setup, choose **Explore with sample wallets**. Drag the handle beside an account to move it, as in
[Sentinel](https://github.com/tetragrammalol/sentinel-android-dojobay). **Network** switches between mainnet and
testnet, which keep separate wallets and totals. Both are simulated. **Settings > Demo data** switches to
other situations, such as no connection or many pending requests.

**Settings > Practise rolling a passphrase** turns rolls of five real dice into words from the EFF Long
Wordlist, following [Ashigaru Desktop](https://github.com/linkinparkrulz/ashigaru-desktop). First-time setup
has the same step. The demo forgets the rolls when you leave the screen.

## Check it

```sh
./gradlew test lintDebug              # logic, flows, contrast, accessibility labels, lint
./gradlew :app:recordRoborazziDebug :demo:recordRoborazziDebug # redraws the screenshots of both
./gradlew connectedDebugAndroidTest   # signing with Android's Keystore, on a phone or emulator
(cd ../rust && cargo test)            # the signing library, without Android
```

To test against a real Dojo and two Sorobans on your own computer, see
[infrastructure/dojo-test](infrastructure/dojo-test/README.md). To test messages through a real Soroban, run
`infrastructure/soroban-test/test.sh`.

## Layout

| Path | What it holds |
|---|---|
| `rust/signer` | One member's share of a wallet: setup, signing, backup and encrypted storage. See [how it works](docs/signing-library.md) |
| `android/core/signer` | The library's Kotlin interface, and the Keystore keys that protect its storage |
| `android/signingtest` | The signing test app |
| `android/core/dojo` | Tor, Dojo, Soroban and Dojo Bay, without Android code. See [how it works](docs/dojo-connection.md) |
| `android/dojotest` | The Dojo test app |
| `android/core/collaboration` | Invitations and sessions between people, whatever carries the messages. See [how it works](docs/messaging.md) |
| `android/infrastructure/soroban` | Carries those messages through Soroban, encrypted by Ashigaru's client |
| `android/infrastructure/ashigaru-client` | The parts of Ashigaru's own source that this needs, unchanged. GPLv3 |
| `android/features/walletcreation` | Makes a shared wallet, by carrying the signing library's letters through a session |
| `android/features/proposals` | Pays from a shared wallet: finds its coins through a Dojo, and carries proposals and approvals. See [how it works](docs/payments.md) |
| `android/features/backup` | Writes a member's encrypted `yumitori.txt`, and restores shared wallets from it. See [how it works](docs/backup.md) |
| `android/features/phone` | One person's app without its look: profile, people, wallets, payments, backup, and the pages that two apps share |
| `android/app` | Yumitori Testnet: navigation, the designed screens and the PIN. See [the app lock and QR codes](docs/lock-and-scanning.md) |
| `android/messagingtest` | The messages test app, and the test with three people |
| `infrastructure/soroban-test` | Lets three programs make a wallet through a real Soroban server on this computer |
| `infrastructure/dojo-test` | Starts a real Dojo, two Sorobans and Bitcoin on a private Tor network |
| `android/core/model` | Plain Kotlin: amounts, coin selection, dice passphrases, sample data and what each action does |
| `android/core/designsystem` | Theme, icons, components and their previews |
| `android/demo` | The demo's screens and navigation |
| `android/app/screenshots`, `android/demo/screenshots` | Every main screen, plus hidden and large-type versions |

## What the demo leaves open

- `SpendPlan`, `Proposal` and the other model classes describe the demo, not a wallet or message format.
- The demo doesn't use the signing library or the Dojo connection, and its PayNyms are samples. What works is in
  Yumitori Testnet. The demo stays to show what is still planned, such as personal accounts.
- `app.phalanx.demo` is a placeholder app ID. A real release needs its own.
- Text is English only and not yet in string resources.

Fonts are Inter and IBM Plex Mono, under the SIL Open Font License. The "EFF Long
Wordlist" is by the [Electronic Frontier Foundation](https://www.eff.org/dice), used unchanged under
[CC BY 3.0 US](https://creativecommons.org/licenses/by/3.0/us/).

## License

Yumitori is free software under the [GNU General Public License, version 3](LICENSE) (GPL-3.0-only). It comes without any warranty.
Yumitori Testnet and the messages test app list the licenses of everything inside them. After changing their libraries, run
`android/features/phone/licenses/collect.py`.
These parts keep their own terms:

| Part | License |
|---|---|
| `android/infrastructure/ashigaru-client` | GPLv3, AGPLv3 and Apache 2.0. See [its README](android/infrastructure/ashigaru-client/README.md) |
| Fonts | SIL Open Font License 1.1 |
| EFF Long Wordlist | CC BY 3.0 US |

An app that contains Ashigaru's client may only be given to others together with its whole source code, on these terms.
