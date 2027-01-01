**Development specification 0.2.0 — Android Bitcoin wallet with collaborative accounts**

## Product goal

Yumitori is a Bitcoin HD wallet with native support for collaborative threshold accounts. People can bring an existing wallet, PayNym and contacts, or start fresh.

Alice, Bob and Charlie install the app, establish PayNym identities and verify each other. Alice invites Bob and Charlie into a 2-of-3 wallet. All agree on the configuration, complete distributed setup and verify backups. Each can independently receive and monitor Bitcoin. Alice proposes a spend. Bob reviews and approves. They complete signing and broadcast through Dojo while Charlie is offline. Any other authorized pair must be able to do the same without the original organizer. No service has custody.

## Personal wallet and account architecture

- Yumitori shall support a personal Bitcoin hierarchical deterministic wallet using BIP39 recovery words, optional BIP39 passphrase protection and BIP32 derivation.
- The default personal spending account shall use BIP84 Native SegWit. A BIP86 Taproot account shall be supported alongside it.
- A BIP47 identity shall be derived from the same personal wallet seed, providing compatibility with the existing PayNym ecosystem, including registration, authentication, following, notification transactions and payment discovery.
- Yumitori shall support recovery from compatible BIP39 wallets and verified versions of encrypted Ashigaru and Samourai backup files.
- Collaborative FROST wallets shall remain independent threshold-controlled Taproot accounts, displayed alongside personal accounts but maintaining separate signing and recovery requirements.
- Yumitori shall introduce a versioned encrypted backup format capable of preserving personal wallet recovery information and supported collaborative wallet recovery material.
- No collaborative wallet operation shall require a funded personal account.
- The original imported backup shall never be overwritten or destructively modified.
- Import compatibility must be validated through integration tests against actual originating wallet implementations using disposable test wallets.

New wallets are created with a passphrase, normally rolled with dice. The passphrase is optional only when restoring a wallet that has none.

[Accounts, backup and recovery](ACCOUNTS.md) has the details.

## Scope

- Support 2-of-2, 2-of-3 and 3-of-5 Taproot wallets. One installation may participate in multiple wallets.
- Create a personal wallet, or restore one from recovery words or an encrypted backup. Receive to and spend from its accounts.
- Create or restore a PayNym identity from that wallet, exchange payment codes, discover contacts, verify identities, send and accept invitations. Send and discover BIP47 payments.
- Receive, monitor, label and select UTXOs in both kinds of account. In collaborative wallets, create, inspect, approve, reject and cancel proposals; sign, broadcast and track confirmations.
- Back up and restore the personal wallet and collaborative participation. Safely handle app restarts, offline participants and interrupted sessions.
- Support mainnet and testnet. Each wallet belongs to one network, named in its invitations and backups. Show one network at a time, with separate totals. Use testnet4: current Dojo releases do not support signet. Mainnet stays off until the independent review passes.
- Order of work: shared custody first. Dojo over Tor comes next because both kinds of account need it. Personal accounts, then backup import, follow. See [roadmap](ROADMAP.md).
- No hardware devices, USB, Bluetooth, firmware or device UI in the MVP. Shared custody must work without on-chain notification. If an existing API requires an on-chain relationship for it, document the blocker.
- Defer participant replacement, threshold changes, advanced scripts, alternate transports, desktop/iOS and other collaborative transaction types. Exclude exchanges, fiat feeds, altcoins, Lightning, Liquid and mixing features. Imported mixing accounts are identified and preserved, not spent.

## Stack and ownership

| Area | Decision |
|---|---|
| Android | Kotlin, Compose, custom Material 3, MVVM, unidirectional state, Hilt, Coroutines/Flow |
| Reuse | Java adapters for compatible Ashigaru/Samourai components |
| Native | Rust, rust-bitcoin, Frostsnap software first, established C dependencies as needed |
| Bridge | UniFFI preferred; JNI where necessary; Gradle and Cargo |
| Data | Room and SQLCipher; Keystore-backed local encryption |
| Personal wallet | BIP39 and BIP32; BIP84 by default; BIP86 supported; BIP44 and BIP49 for recovery |
| Identity | BIP47 payment codes from the personal seed, and compatible PayNym services |
| Messages | Soroban through a transport interface; in-memory transport for tests |
| Bitcoin | P2TR key-path spends for collaborative wallets, P2WPKH and P2TR for personal accounts, PSBT with Taproot support, Dojo |
| Network | Tor by default; explicit Dojo Bay or personal Dojo selection |
| Distribution | Direct APK, F-Droid compatibility target, no Google Play Services or analytics |
| License | GPL-3.0-only, because it fits everything Yumitori includes. See the README |

Keep Rust independent of Android, Compose, Dojo and Soroban. Keep secret operations behind a narrow native interface. Separate personal wallet, identity, participant, signer, transport and coordinator. The personal seed and collaborative shares never mix: each has its own storage and keys, and signing with one never unlocks the other. Do not assume signing material is always exportable to Android. Preserve that boundary for future hardware options without building hardware modules now.

## Integration contracts

### Threshold engine

Use [Frostsnap](https://github.com/frostsnap/frostsnap), [its organization](https://github.com/frostsnap), [secp256kfun](https://github.com/LLFourn/secp256kfun) and [schnorr_fun](https://docs.rs/schnorr_fun/). Phase 0 ran it on a desktop as independent software signers with no hardware. Keep checking independent crates, physical-device dependencies, coordinator assumptions and supported software signers. Validate Bitcoin-specific signing, receiving/change derivation, independent discovery, share backup and public wallet reconstruction. A group public key alone is not a hierarchical wallet. Its address path is not the BIP86 account path, so recovery needs the exact descriptor.

Keep to one implementation. If Frostsnap cannot support the software-only MVP, document why and obtain approval before considering [Zcash Foundation FROST](https://github.com/ZcashFoundation/frost). Do not implement custom cryptography. Follow [BIP340](https://bips.dev/340/), [BIP341](https://bips.dev/341/) and [BIP371](https://bips.dev/371/) for Bitcoin interoperability.

### Identity and communication

Use [BIP47](https://bips.dev/47/) identities separately from signing shares. The identity comes from the personal seed; signing shares do not. Creating an identity and using it for shared custody needs no funds or on-chain notification. Conventional BIP47 payments do use notification transactions, paid from a personal account. Verify directory compatibility. Do not treat a public profile as proof of ownership. Offer independent identity verification. Do not imply existing wallets can sign new FROST sessions. When restoring, look up the existing PayNym before offering to register one. The directory mixes testnet and mainnet payment codes, so never infer a network from an entry.

Show each person's pepehash, the picture the PayNym server supplies for a payment code, throughout collaborative wallets. It is a recognition aid, not verification.

Keep transport delivery, session state and protocol logic separate. Require authenticated, confidential communication, session isolation, replay protection, consistent multi-party agreement and explicit handling of duplicate, delayed, missing and conflicting messages. Pairwise delivery alone does not guarantee consistent broadcast. Relays are untrusted. No mandatory application-operated coordinator, account or recovery server.

### Blockchain backend

Support Dojo Bay and personal Dojo pairing by QR or manual entry. Check authentication, refresh, onion connectivity, version, network, capabilities and health. Support saved configurations and explicit switching. Never silently fall back to a public explorer or community backend. Explain that the backend can associate submitted wallet data even over Tor.

Dojo 1.30.0 refuses BIP86 extended keys. Register Taproot addresses one by one for personal and collaborative accounts, and require a full-history indexer for recovery. Treat errors and the first moments after a start as unknown, never as a zero balance.

Check Taproot discovery, historical rescan, address registration, raw transactions, balance, UTXOs, confirmations, fees, mempool, broadcasting and live updates where supported. Participants may use different backends. Each must independently verify the proposed spend, including previous outputs, fees, destination and change. A coordinator is not the source of truth.

## Security and recovery requirements

- A BIP39 identity backup is not automatically a FROST share backup. Document the distinction in onboarding and recovery. Design the versioned, encrypted `yumitori.txt` format before accepting funds, and warn when a new backup is required.
- Protect recovery words, passphrases, shares, backend credentials and local records. Never log secrets or expose them through notifications, system backups, diagnostics or previews. Keep local Keystore protection separate from portable recovery.
- Follow the selected library's signing lifecycle. Never transmit private nonces or reuse them after abort, crash, rollback or restore. Fail closed when state is ambiguous. A restored backup must not reactivate transient signing state.
- Review and explicitly authorize the exact transaction. Invalidate approvals on proposal changes. Never sign just because a request was viewed.
- Test address allocation across offline participants, rescan gaps, threshold availability, lost organizers, lost phones and backend outages. State what cannot be recovered if too few shares survive.
- No real funds, recovery words or wallet backups until backup restoration and independent review pass. Importing a backup hands Yumitori every key in that wallet, so test with disposable wallets only. The review covers personal keys, imports and `yumitori.txt` as well as FROST. See [roadmap](ROADMAP.md).

## Suggested layout

```text
android/
  app/
  core/{common,database,security,networking,navigation,designsystem}/
  infrastructure/{tor,dojo,paynym,soroban,nativebindings}/
  features/{onboarding,identity,personalwallet,wallets,walletdetail,walletcreation}/
  features/{transactions,proposals,receive,send,coincontrol}/
  features/{participants,activity,contacts,backup,recovery,walletimport,network,settings}/
rust/{wallet-core,personal-wallet,bitcoin,threshold-wallet,signer,transaction,recovery,bindings}/
protocol/{identity,collaboration,interoperability,wallet-format,test-vectors}/
infrastructure/{regtest,dojo,soroban,docker}/
tests/{integration,interoperability,recovery,end-to-end}/
docs/{architecture,decisions,threat-model,recovery,self-hosting}/
```

These are logical boundaries, not a requirement to create a Gradle module for each feature.
