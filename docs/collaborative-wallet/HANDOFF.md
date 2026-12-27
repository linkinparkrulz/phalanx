**Development specification 0.1.0 — Android collaborative Taproot wallet**

## Product goal

Alice, Bob and Charlie install the app, establish PayNym identities and verify each other. Alice invites Bob and Charlie into a 2-of-3 wallet. All agree on the configuration, complete distributed setup and verify backups. Each can independently receive and monitor Bitcoin. Alice proposes a spend. Bob reviews and approves. They complete signing and broadcast through Dojo while Charlie is offline. Any other authorized pair must be able to do the same without the original organizer. No service has custody.

## Scope

- Support 2-of-2, 2-of-3 and 3-of-5 Taproot wallets. One installation may participate in multiple wallets.
- Create or restore an identity, exchange payment codes, discover contacts, verify identities, send and accept invitations. No personal funding requirement.
- Receive, monitor, label and select UTXOs; create, inspect, approve, reject and cancel proposals; sign, broadcast and track confirmations.
- Back up and restore participation. Safely handle app restarts, offline participants and interrupted sessions.
- No personal spending wallet, conventional BIP47 payments, on-chain notification flow, hardware devices, USB, Bluetooth, firmware or device UI in the MVP. If an existing API requires an on-chain relationship, document the blocker instead of adding a spending account.
- Defer participant replacement, threshold changes, advanced scripts, alternate transports, desktop/iOS and other collaborative transaction types. Exclude exchanges, fiat feeds, altcoins, Lightning, Liquid and mixing features.

## Stack and ownership

| Area | Decision |
|---|---|
| Android | Kotlin, Compose, custom Material 3, MVVM, unidirectional state, Hilt, Coroutines/Flow |
| Reuse | Java adapters for compatible Ashigaru/Samourai components |
| Native | Rust, rust-bitcoin, Frostsnap software first, established C dependencies as needed |
| Bridge | UniFFI preferred; JNI where necessary; Gradle and Cargo |
| Data | Room and SQLCipher; Keystore-backed local encryption |
| Identity | BIP47 payment codes and compatible PayNym services |
| Messages | Soroban through a transport interface; in-memory transport for tests |
| Bitcoin | P2TR key-path spends, PSBT with Taproot support, Dojo |
| Network | Tor by default; explicit Dojo Bay or personal Dojo selection |
| Distribution | Direct APK, F-Droid compatibility target, no Google Play Services or analytics |
| License | GPL-3.0 preferred, subject to review; not a license grant |

Keep Rust independent of Android, Compose, Dojo and Soroban. Keep secret operations behind a narrow native interface. Separate identity, participant, signer, transport and coordinator. Do not assume signing material is always exportable to Android. Preserve that boundary for future hardware options without building hardware modules now.

## Integration contracts

### Threshold engine

Evaluate [Frostsnap](https://github.com/frostsnap/frostsnap), [its organization](https://github.com/frostsnap), [secp256kfun](https://github.com/LLFourn/secp256kfun) and [schnorr_fun](https://docs.rs/schnorr_fun/). Identify independent crates, physical-device dependencies, coordinator assumptions and supported software signers. Validate Bitcoin-specific signing, receiving/change derivation, independent discovery, share backup and public wallet reconstruction. A group public key alone is not a hierarchical wallet. Do not assume conventional BIP86 account support.

Prefer one reviewed implementation. If Frostsnap cannot support the software-only MVP, document why and obtain approval before considering [Zcash Foundation FROST](https://github.com/ZcashFoundation/frost). Do not implement custom cryptography. Follow [BIP340](https://bips.dev/340/), [BIP341](https://bips.dev/341/) and [BIP371](https://bips.dev/371/) for Bitcoin interoperability.

### Identity and communication

Use [BIP47](https://bips.dev/47/) identities separately from signing shares. Verify directory compatibility and identity-only use without on-chain notification. Do not treat a public profile as proof of ownership. Offer independent identity verification. Do not imply existing wallets can sign new FROST sessions.

Keep transport delivery, session state and protocol logic separate. Require authenticated, confidential communication, session isolation, replay protection, consistent multi-party agreement and explicit handling of duplicate, delayed, missing and conflicting messages. Pairwise delivery alone does not guarantee consistent broadcast. Relays are untrusted. No mandatory application-operated coordinator, account or recovery server.

### Blockchain backend

Support Dojo Bay and personal Dojo pairing by QR or manual entry. Check authentication, refresh, onion connectivity, version, network, capabilities and health. Support saved configurations and explicit switching. Never silently fall back to a public explorer or community backend. Explain that the backend can associate submitted wallet data even over Tor.

Check Taproot discovery, historical rescan, address registration, raw transactions, balance, UTXOs, confirmations, fees, mempool, broadcasting and live updates where supported. Participants may use different backends. Each must independently verify the proposed spend, including previous outputs, fees, destination and change. A coordinator is not the source of truth.

## Security and recovery requirements

- A BIP39 identity backup is not automatically a FROST share backup. Document the distinction in onboarding and recovery. Design a versioned, encrypted, portable recovery format before accepting funds.
- Protect shares, backend credentials and local records. Never log secrets or expose them through notifications, system backups, diagnostics or previews. Keep local Keystore protection separate from portable recovery.
- Follow the selected library's signing lifecycle. Never transmit private nonces or reuse them after abort, crash, rollback or restore. Fail closed when state is ambiguous. A restored backup must not reactivate transient signing state.
- Review and explicitly authorize the exact transaction. Invalidate approvals on proposal changes. Never sign just because a request was viewed.
- Test address allocation across offline participants, rescan gaps, threshold availability, lost organizers, lost phones and backend outages. State what cannot be recovered if too few shares survive.
- No production funds until backup restoration and independent review pass. See [roadmap](ROADMAP.md).

## Suggested layout

```text
android/
  app/
  core/{common,database,security,networking,navigation,designsystem}/
  infrastructure/{tor,dojo,paynym,soroban,nativebindings}/
  features/{onboarding,identity,wallets,walletdetail,walletcreation}/
  features/{transactions,proposals,receive,send,coincontrol}/
  features/{participants,activity,contacts,backup,recovery,network,settings}/
rust/{wallet-core,bitcoin,threshold-wallet,signer,transaction,recovery,bindings}/
protocol/{identity,collaboration,interoperability,wallet-format,test-vectors}/
infrastructure/{regtest,dojo,soroban,docker}/
tests/{integration,interoperability,recovery,end-to-end}/
docs/{architecture,decisions,threat-model,recovery,self-hosting}/
```

These are logical boundaries, not a requirement to create a Gradle module for each feature.
