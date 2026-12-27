**Collaborative Bitcoin wallet — development handoff v0.1.0**

Build a standalone Android app for shared Bitcoin custody. Use Frostsnap's software libraries first if suitable. Hardware integration and a personal spending wallet are out of scope. Keep the design familiar to Sentinel and Ashigaru users, with original branding, compact layouts and a blue/gunmetal palette.

## Start here

1. Read [Product and architecture](HANDOFF.md) for scope, responsibilities and decisions.
2. Start [Phase 0](ROADMAP.md) and the mock Compose prototype in parallel. Record evidence before selecting dependencies or wallet formats.
3. Follow [Design system](DESIGN.md) and [Screen specifications](SCREENS.md). The [Compose palette](samples/AppColors.kt) is a source template, not an installed module. Copy it into the design system's Kotlin source set and adapt the package declaration. It requires Compose UI graphics.

This is a planning package, not a functioning wallet. No library, backend or protocol compatibility is implied. Never use real funds in prototypes. No mainnet release without independent review.
