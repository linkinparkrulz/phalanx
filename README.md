# Phalanx

A planned Android Bitcoin wallet: a personal wallet and PayNym, with shared 2-of-2, 2-of-3 or 3-of-5
accounts beside it, using FROST and Taproot. The plan is in [docs/collaborative-wallet](docs/collaborative-wallet/README.md).

**Nothing here can hold Bitcoin yet.** There are two separate apps:

- **Phalanx Demo** shows every planned screen with sample data. It has no keys and no signing.
- **Phalanx Signing Test** has the real signing library and secure storage, with a practice wallet whose
  members all live on one phone. It can't see or send coins, so never pay to its addresses.

Neither has network permission. Never type real recovery words or credentials into them.

## Try it

You need JDK 21, the Android SDK (platform 37.1), its NDK 28.2.13676358, and
[rustup](https://rustup.rs). Gradle builds the Rust library itself, on Linux or macOS.

```sh
cd android
./gradlew :app:installDebug           # the demo
./gradlew :signingtest:installDebug   # the signing test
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

## Layout

| Path | What it holds |
|---|---|
| `rust/signer` | One member's share of a wallet: setup, signing, backup and encrypted storage. See [how it works](docs/signing-library.md) |
| `android/core/signer` | The library's Kotlin interface, and the Keystore keys that protect its storage |
| `android/signingtest` | The signing test app |
| `android/core/model` | Plain Kotlin: amounts, coin selection, dice passphrases, sample data and what each action does |
| `android/core/designsystem` | Theme, icons, components and their previews |
| `android/app` | The demo's screens and navigation |
| `android/screenshots` | Every main screen, plus hidden, offline, small and large-type versions |

## What the demo leaves open

- `SpendPlan`, `Proposal` and the other model classes describe the demo, not a wallet or message format.
- The demo doesn't use the signing library yet. Dojo, PayNym, Soroban and Tor aren't in either app.
- `app.phalanx.demo` is a placeholder app ID. A real release needs its own.
- Text is English only and not yet in string resources.

Fonts are Inter and IBM Plex Mono, under the SIL Open Font License. The "EFF Long
Wordlist" is by the [Electronic Frontier Foundation](https://www.eff.org/dice), used unchanged under
[CC BY 3.0 US](https://creativecommons.org/licenses/by/3.0/us/). The project has no license yet.
