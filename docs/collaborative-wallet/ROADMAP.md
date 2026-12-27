**Delivery checklist — feasibility first, mock UI in parallel**

## Phase 0: verify before committing

All items below are unverified. Record upstream URL, revision, license, build instructions, test evidence, gaps, owner and decision. Pin versions only after review. Do not replace a chosen dependency silently.

- [ ] 0A: Inspect Frostsnap Rust crates. Prove independent software-only participant operation, Android build feasibility, coordinator independence, deterministic receive/change, recovery and Bitcoin interoperability. Document any hardware assumptions. No hardware work.
- [ ] 0B: Inventory maintained Ashigaru/Samourai Java clients for BIP47, PayNyms, Soroban, Dojo and Tor. Check licenses, dependencies, Android APIs and Google-free operation.
- [ ] 0C: Verify Dojo Bay onboarding permission, availability, networks, limits and authentication. Test personal Dojo separately. Prove discovery and historical recovery of the selected Taproot wallet representation, not just transaction decoding.
- [ ] 0D: Test identity exchange without funds or notification transactions. Validate Soroban multi-party suitability, confidentiality, delivery and consistency requirements. Identify extensions versus existing interoperability.
- [ ] 0E: Document custody assumptions, recovery materials, device loss, relay and backend trust, address coordination, state rollback and interrupted signing. Review wallet format before freezing it.

**Exit:** publish a feasibility report with a decision for every blocker. Do not promise interoperability until demonstrated. If a community service lacks a test network, use a controlled fixture and clearly mark live compatibility unverified.

## Implementation milestones

| Phase | Deliverable and acceptance test |
|---|---|
| 1A | Build native Android shell, Gradle/Cargo integration, secure storage and CI. Rust tests run without Android. |
| 1B | Build [theme and components](DESIGN.md) with previews, accessible contrast, large fonts and hidden balances. |
| 1C | Ship a clearly labeled offline mock APK covering [screen flows](SCREENS.md). No real deposit addresses or signing. |
| 2 | Pair Dojo over Tor; detect bad credentials and network mismatch; discover and broadcast test transactions. Verify no silent fallback. |
| 3 | Two installations restore and verify identities without personal spending accounts. |
| 4 | Three installations exchange invitations and agree on one configuration. Test delays, duplicates, cancellation, disagreement and process death. |
| 5 | Create a software-only 2-of-3 wallet. Verify backups, matching receive/change derivation, independent monitoring and restored discovery on regtest. |
| 6 | Each authorized pair spends with the third offline, including the initiator. Verify explicit review, rejection, fee/change checks and broadcast. |
| 7 | Restore clean devices and simulate interrupted sessions and infrastructure loss. Confirm old signing sessions cannot resume unsafely. |
| 8 | Run 2-of-2, 2-of-3 and 3-of-5 end-to-end on regtest, then signet where supported. Test insufficient approval and distinct backends. |
| 9 | Independent cryptographic integration and Android review. Resolve findings, document limitations and publish recovery instructions. |
| 10 | Public test beta, reproducible release process and self-hosting docs. Separate mainnet decision after review. |

## First handoff deliverables

- [ ] Feasibility report, dependency inventory and decision log.
- [ ] Threat model and recovery acceptance criteria.
- [ ] Mock APK, preview screenshots and accessibility checks.
- [ ] Reproducible local test instructions and list of remaining blockers.
