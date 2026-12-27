# Phalanx

A planned Android wallet for holding Bitcoin together: 2-of-2, 2-of-3 or 3-of-5, using FROST and
Taproot. The plan is in [docs/collaborative-wallet](docs/collaborative-wallet/README.md).

**Nothing here can hold Bitcoin yet.** There are three separate apps:

- **Phalanx Demo** shows every planned screen with sample data. It has no keys and no signing.
- **Phalanx Signing Test** has the real signing library and secure storage, with a practice wallet whose
  members all live on one phone. It can't see or send coins, so never pay to its addresses.
- **Phalanx Dojo Test** connects to a real testnet Dojo through Tor. It looks up addresses and sends transactions
  that another wallet signed. It has no wallet keys.

The first two have no network permission, and the third has no keys. Never type real recovery words or mainnet credentials into them.

## Try it

You need JDK 21, the Android SDK (platform 37.1), its NDK 28.2.13676358, and
[rustup](https://rustup.rs). Gradle builds the Rust library itself, on Linux or macOS.

```sh
cd android
./gradlew :app:installDebug           # the demo
./gradlew :signingtest:installDebug   # the signing test
./gradlew :dojotest:installDebug      # the Dojo test
```

On the demo's first screen, choose **Explore with sample wallets**. **Network** switches between mainnet and
testnet, which keep separate wallets and totals. Both are simulated. **Settings > Demo data** switches to
other situations, such as no connection or many pending requests.

## Check it

```sh
./gradlew test lintDebug              # logic, flows, contrast, accessibility labels, lint
./gradlew :app:recordRoborazziDebug   # redraws android/screenshots
./gradlew connectedDebugAndroidTest   # signing with Android's Keystore, on a phone or emulator
(cd ../rust && cargo test)            # the signing library, without Android
```

To test against a real Dojo and two Sorobans on your own computer, see
[infrastructure/dojo-test](infrastructure/dojo-test/README.md).

## Layout

| Path | What it holds |
|---|---|
| `rust/signer` | One member's share of a wallet: setup, signing, backup and encrypted storage. See [how it works](docs/signing-library.md) |
| `android/core/signer` | The library's Kotlin interface, and the Keystore keys that protect its storage |
| `android/signingtest` | The signing test app |
| `android/core/dojo` | Tor, Dojo, Soroban and Dojo Bay, without Android code. See [how it works](docs/dojo-connection.md) |
| `android/dojotest` | The Dojo test app |
| `infrastructure/dojo-test` | Starts a real Dojo, two Sorobans and Bitcoin on a private Tor network |
| `android/core/model` | Plain Kotlin: amounts, coin selection, sample data and what each action does |
| `android/core/designsystem` | Theme, icons, components and their previews |
| `android/app` | The demo's screens and navigation |
| `android/screenshots` | Every main screen, plus hidden, offline, small and large-type versions |

## What the demo leaves open

- `SpendPlan`, `Proposal` and the other model classes describe the demo, not a wallet or message format.
- The demo doesn't use the signing library or the Dojo connection yet. PayNym isn't in any app.
- `app.phalanx.demo` is a placeholder app ID. A real release needs its own.
- Text is English only and not yet in string resources.

Fonts are Inter and IBM Plex Mono, under the SIL Open Font License. The project has no license yet.
