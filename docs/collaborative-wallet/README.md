**Yumitori — development handoff v0.2.0**

Build a standalone Android Bitcoin wallet with native support for collaborative threshold accounts. A personal HD wallet and PayNym identity sit alongside shared FROST wallets, and existing Ashigaru and Samourai users should be able to bring their wallets with them. Shared custody is the distinguishing feature and is built first. Use Frostsnap's software libraries. Hardware integration is out of scope. Keep the design familiar to Sentinel and Ashigaru users, with original branding, compact layouts and a blue/grey palette.

## Start here

1. Read [Product and architecture](HANDOFF.md) for scope, responsibilities and decisions.
2. Read [Accounts, backup and recovery](ACCOUNTS.md) for how personal and collaborative accounts differ, and what each backup restores.
3. Follow the [Roadmap](ROADMAP.md). Record evidence before selecting dependencies or wallet formats.
4. Follow [Design system](DESIGN.md) and [Screen specifications](SCREENS.md). The [Compose palette](samples/AppColors.kt) is a source template, not an installed module. Copy it into the design system's Kotlin source set and adapt the package declaration. It requires Compose UI graphics.

This is a planning package, not a functioning wallet. No library, backend or protocol compatibility is implied. Backup import has only been tested on a computer. Never use real funds, real recovery words or real wallet backups in prototypes. No mainnet release without independent review.
