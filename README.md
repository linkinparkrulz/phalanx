# Phalanx

A planned Android wallet for holding Bitcoin together: 2-of-2, 2-of-3 or 3-of-5, using FROST and
Taproot. The plan is in [docs/collaborative-wallet](docs/collaborative-wallet/README.md).

**What exists today is a demo with sample data.** It can't hold, receive or send Bitcoin. It has no
keys, no signing and no network permission. Never type real recovery words or credentials into it.

## Try it

You need JDK 21 and the Android SDK (platform 37.1).

```sh
cd android
./gradlew installDebug
```

On the first screen, choose **Explore with sample wallets**. **Network** switches between mainnet and
testnet, which keep separate wallets and totals. Both are simulated. **Settings > Demo data** switches to
other situations, such as no connection or many pending requests.

**Settings > Practise rolling a passphrase** turns rolls of five real dice into words from the EFF Long
Wordlist, following [Ashigaru Desktop](https://github.com/linkinparkrulz/ashigaru-desktop). First-time setup
has the same step. The demo forgets the rolls when you leave the screen.

## Check it

```sh
./gradlew test lintDebug              # logic, flows, contrast, accessibility labels, lint
./gradlew :app:recordRoborazziDebug   # redraws android/screenshots
```

## Layout

| Path | What it holds |
|---|---|
| `android/core/model` | Plain Kotlin: amounts, coin selection, dice passphrases, sample data and what each action does |
| `android/core/designsystem` | Theme, icons, components and their previews |
| `android/app` | Screens and navigation |
| `android/screenshots` | Every main screen, plus hidden, offline, small and large-type versions |

## What the demo leaves open

- `SpendPlan`, `Proposal` and the other model classes describe the demo, not a wallet or message format.
- The FROST library, Dojo, PayNym, Soroban and Tor integrations wait for the feasibility report.
- Secure storage, Hilt and the Rust build (the rest of milestone 1A) come with the first real integration.
- `app.phalanx.demo` is a placeholder app ID. A real release needs its own.
- Text is English only and not yet in string resources.

Fonts are Inter and IBM Plex Mono, under the SIL Open Font License. The "EFF Long
Wordlist" is by the [Electronic Frontier Foundation](https://www.eff.org/dice), used unchanged under
[CC BY 3.0 US](https://creativecommons.org/licenses/by/3.0/us/). The project has no license yet.
