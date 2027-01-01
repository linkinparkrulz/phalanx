**Delivery checklist — feasibility first, shared custody before personal accounts**

## Phase 0: verify before committing

First results are from 2026-12-27, on a desktop with private test chains. Nothing has been tested on live services, over Tor or in a real phone app. An item stays unticked until its remaining work is done. Record upstream URL, revision, license, build instructions, test evidence, gaps, owner and decision. Pin versions only after review. Do not replace a chosen dependency silently.

- [ ] 0A: Inspect Frostsnap Rust crates. Prove independent software-only participant operation, Android build feasibility, coordinator independence, deterministic receive/change, recovery and Bitcoin interoperability. Document any hardware assumptions. No hardware work. **So far:** all three wallet sizes, spending and threshold recovery work on a desktop, and the library compiles for Android. **Left:** run on a phone.
- [ ] 0B: Inventory maintained Ashigaru/Samourai Java clients for BIP47, PayNyms, Soroban, Dojo and Tor. Check licenses, dependencies, Android APIs and Google-free operation. **So far:** the BIP47 and Soroban modules bundled in Ashigaru Mobile 1.2.0 work on a desktop. **Left:** run them in an Android app and check the release signature.
- [ ] 0C: Verify Dojo Bay onboarding permission, availability, networks, limits and authentication. Test personal Dojo separately. Prove discovery and historical recovery of the selected Taproot wallet representation, not just transaction decoding. **So far:** Dojo 1.30.0 tracks and broadcasts Taproot when addresses are registered one by one, and needs a full-history indexer. It works over Tor. **Left:** a personal Dojo on a phone, and Dojo Bay permission and limits.
- [ ] 0D: Test identity exchange without funds or notification transactions. Validate Soroban multi-party suitability, confidentiality, delivery and consistency requirements. Identify extensions versus existing interoperability. **So far:** unfunded identities exchange encrypted messages through one local Soroban server, and a 2-of-3 wallet was created and spent that way. Messages also cross between two Soroban servers. **Left:** the live PayNym directory and the live Soroban network.
- [ ] 0E: Document custody assumptions, recovery materials, device loss, relay and backend trust, address coordination, state rollback and interrupted signing. Review wallet format before freezing it. **So far:** restoring old signing state was shown to reuse nonces, so it must never be backed up. **Left:** format review.
- [ ] 0F: Research backup compatibility, using disposable wallets only. Findings are in [Accounts, backup and recovery](ACCOUNTS.md).

| 0F research task | Priority | Result so far |
|---|---|---|
| Inspect Ashigaru encrypted backup serialization | Critical | Done. Tested with Ashigaru 1.2.0's own code |
| Inspect Samourai encrypted backup serialization | Critical | Read in source. The app was not run |
| Identify backup version differences | Critical | Done. Three versions |
| Establish BIP39 passphrase handling | Critical | Done. Accented passphrases need care |
| Verify availability of reconstructible HD seed material | Critical | Done. Tested with 12 and 24 words |
| Verify BIP47 metadata recovery | Critical | Tested offline. **Left:** the live PayNym service |
| Verify Frostsnap recovery serialization support | Critical | Tested on a desktop. **Left:** add it to the signing library |
| Design versioned Yumitori backup format | Critical | Proposed. **Left:** Jordan's approval and independent review |
| Test backup round-trip restoration | Critical | Prototype tested on a computer. **Left:** on a phone |
| Identify specialized account derivation paths | High | Done |
| Test BIP86 derivation after backup restoration | High | Done |
| Test concurrent Ashigaru and Yumitori wallet discovery | High | Read in source. **Left:** run both apps against one Dojo |

Also left: open a file made by the real Ashigaru app on a phone, and time unlocking on a slow phone.

**Exit:** publish a feasibility report with a decision for every blocker. Do not promise interoperability until demonstrated. What is left of 0F blocks phases 11 and 12, not shared custody. If a community service lacks a test network, use a controlled fixture and clearly mark live compatibility unverified.

## Implementation milestones

Phases 2 to 8 deliver shared custody. Personal accounts, backup files and imports follow in 9 to 12. The offline demo covers 1B and 1C, but its screens follow version 0.1.0 of the plan.

| Phase | Deliverable and acceptance test |
|---|---|
| 1A | Build native Android shell, Gradle/Cargo integration, secure storage and CI. Rust tests run without Android. |
| 1B | Build [theme and components](DESIGN.md) with previews, accessible contrast, large fonts and hidden balances. |
| 1C | Ship a clearly labeled offline mock APK covering [screen flows](SCREENS.md). No real deposit addresses or signing. |
| 2 | Pair Dojo over Tor; detect bad credentials and network mismatch; discover and broadcast test transactions. Verify no silent fallback. **So far:** all of it works in [a separate test app](../dojo-connection.md) and against a local Dojo over a private Tor network. **Left:** a real Dojo from a phone, pairing by QR code, and the wallet itself using it. |
| 3 | Two installations create or restore BIP39 recovery words, roll a passphrase when creating, derive BIP47 identities and verify each other, with no funds and no notification transaction. |
| 4 | Three installations exchange invitations and agree on one configuration. Test delays, duplicates, cancellation, disagreement and process death. |
| 5 | Create a software-only 2-of-3 wallet. Verify backups, matching receive/change derivation, independent monitoring and restored discovery on regtest. |
| 6 | Each authorized pair spends with the third offline, including the initiator. Verify explicit review, rejection, fee/change checks and broadcast. |
| 7 | Restore clean devices and simulate interrupted sessions and infrastructure loss. Restore one lost phone's share while the others keep theirs. Confirm old signing sessions cannot resume unsafely. |
| 8 | Run 2-of-2, 2-of-3 and 3-of-5 end-to-end on regtest, then testnet4. Test insufficient approval and distinct backends. |
| 9 | Personal accounts from the same words: BIP84 receive and spend, BIP86 support, and discovery of funded BIP44, BIP49 and BIP86 accounts. Verify that addresses match other wallets and that balances stay separate from collaborative ones. |
| 10 | PayNym payments: following, notification transactions, sending, and discovering received payments. Test against an existing wallet. |
| 11 | `yumitori.txt` export and restore, after 0F. Verify a round trip on a clean device, the new-backup warning, and that no signing state is ever saved or restored. |
| 12 | Import verified Ashigaru and Samourai backup versions, and words from Stack Wallet and Sparrow. Test against the actual originating apps with disposable wallets, including specialized accounts and both apps in use at once. Confirm the original file is unchanged. |
| 13 | Independent review of the cryptographic integration, Android app, personal keys, imports and backup format. Resolve findings, document limitations and publish recovery instructions. No real wallets, backups or mainnet before this passes. |
| 14 | Public test beta, reproducible release process and self-hosting docs. Separate mainnet decision after review. |

## First handoff deliverables

- [ ] Feasibility report, dependency inventory and decision log.
- [ ] Threat model and recovery acceptance criteria.
- [ ] Backup compatibility findings and the `yumitori.txt` format proposal.
- [ ] Mock APK, preview screenshots and accessibility checks.
- [ ] Reproducible local test instructions and list of remaining blockers.
