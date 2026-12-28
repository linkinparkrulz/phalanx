# Phalanx

A planned Android Bitcoin wallet: a personal wallet and PayNym, with shared 2-of-2, 2-of-3 or 3-of-5
accounts beside it, using FROST and Taproot. The plan is in [docs/collaborative-wallet](docs/collaborative-wallet/README.md).

**Nothing here is for real Bitcoin yet.** There are four separate apps:

- **Phalanx Demo** shows every planned screen with sample data. It has no keys and no signing.
- **Phalanx Signing Test** has the real signing library and secure storage, with a practice wallet whose
  members all live on one phone. It can't see or send coins, so never pay to its addresses.
- **Phalanx Dojo Test** connects to a real testnet Dojo through Tor. It looks up addresses and sends transactions
  that another wallet signed. It has no wallet keys.
- **Phalanx Messages Test** lets three phones make a real shared wallet on Testnet4, with encrypted messages through a
  Soroban over Tor, and pay from it: one person proposes, others approve, and the payment goes out through a testnet Dojo. It makes
  a throwaway payment code. It has no backup, so only use testnet coins that you can lose.

The first two have no network permission, and the Dojo test has no wallet keys. Never type real recovery words or mainnet credentials into them.

## Try it

You need JDK 21, the Android SDK (platform 37.1), its NDK 28.2.13676358, and
[rustup](https://rustup.rs). Gradle builds the Rust library itself, on Linux or macOS.

```sh
cd android
./gradlew :app:installDebug           # the demo
./gradlew :signingtest:installDebug   # the signing test
./gradlew :dojotest:installDebug      # the Dojo test
./gradlew :messagingtest:installDebug # the messages test. Add -Pperson=Alice for a copy of its own with that name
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
./gradlew :app:recordRoborazziDebug   # redraws android/screenshots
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
| `android/messagingtest` | The messages test app |
| `infrastructure/soroban-test` | Lets three programs make a wallet through a real Soroban server on this computer |
| `infrastructure/dojo-test` | Starts a real Dojo, two Sorobans and Bitcoin on a private Tor network |
| `android/core/model` | Plain Kotlin: amounts, coin selection, dice passphrases, sample data and what each action does |
| `android/core/designsystem` | Theme, icons, components and their previews |
| `android/app` | The demo's screens and navigation |
| `android/screenshots` | Every main screen, plus hidden, offline, small and large-type versions |

## What the demo leaves open

- `SpendPlan`, `Proposal` and the other model classes describe the demo, not a wallet or message format.
- The demo doesn't use the signing library or the Dojo connection yet. PayNym is only in the Dojo test,
  to show who runs a Dojo.
- `app.phalanx.demo` is a placeholder app ID. A real release needs its own.
- Text is English only and not yet in string resources.

Fonts are Inter and IBM Plex Mono, under the SIL Open Font License. The "EFF Long
Wordlist" is by the [Electronic Frontier Foundation](https://www.eff.org/dice), used unchanged under
[CC BY 3.0 US](https://creativecommons.org/licenses/by/3.0/us/).

## License

Phalanx is free software under the [GNU General Public License, version 3](LICENSE) (GPL-3.0-only). It comes without any warranty.
The messages test app lists the licenses of everything inside it. After changing its libraries, run
`android/messagingtest/licenses/collect.py`.
These parts keep their own terms:

| Part | License |
|---|---|
| `android/infrastructure/ashigaru-client` | GPLv3, AGPLv3 and Apache 2.0. See [its README](android/infrastructure/ashigaru-client/README.md) |
| Fonts | SIL Open Font License 1.1 |
| EFF Long Wordlist | CC BY 3.0 US |

An app that contains Ashigaru's client may only be given to others together with its whole source code, on these terms.
