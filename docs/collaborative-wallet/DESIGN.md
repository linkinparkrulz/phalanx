**Design system — blue and gunmetal**

Use Sentinel as the primary layout reference for accounts, balances and history. Take visual restraint and technical typography from Ashigaru, and coin control and collaboration patterns from Samourai. Use original branding, assets and icons. Collect reference screenshots for the intended app versions before final visual review.

## Character

Dark, compact, functional and readable. Use flat surfaces, subtle separators and minimal elevation. Let blue guide attention. Rough visual distribution: 65% dark background, 25% gunmetal surfaces, 7% blue, 3% status colours. No decorative gradients, oversized cards, pill-heavy controls, promotional screens or unnecessary animation. Use a custom Material 3 theme; disable wallpaper colours and excessive tinting.

## Palette

The [Compose palette](samples/AppColors.kt) contains the same tokens. Values are proposals, not accessibility certification. Check every foreground/background combination before shipping. Use text or icons with colour for every status.

| Token | Hex | Role |
|---|---|---|
| Midnight | `#101419` | App background |
| DarkGunmetal | `#161C22` | Navigation and secondary background |
| Gunmetal | `#1D252D` | Wallet cards and surfaces |
| LightGunmetal | `#27323D` | Selected and interactive surfaces |
| Steel | `#354350` | Dividers and borders |
| MutedSteel | `#526373` | Disabled elements |
| ArcticBlue | `#5A9FD4` | Primary accent |
| IceBlue | `#82BCE8` | Active elements |
| DeepBlue | `#28618F` | Primary button background |
| SlateBlue | `#233D53` | Selected navigation |
| TextPrimary | `#E8EDF2` | Balances and primary text |
| TextSecondary | `#A2B0BD` | Secondary labels |
| TextMuted | `#8494A4` | Supporting information |
| TextDisabled | `#526373` | Disabled text only |
| White | `#FFFFFF` | Button labels |
| Success | `#64B58A` | Received, connected, confirmed |
| Warning | `#D5A458` | Pending or awaiting action |
| Error | `#D46868` | Errors and destructive actions |
| Information | `#72ABDA` | Informational states |
| Special | `#A394C7` | Reserved |

## Type and spacing

Bundle Inter or Roboto for interface copy and IBM Plex Mono or Roboto Mono for balances, amounts, addresses, transaction IDs, fingerprints, payment codes, heights and fee rates. No remote fonts. Respect system font scaling and small screens.

| Element | Size | Weight |
|---|---|---|
| Main balance | 32–36 sp | Medium |
| Wallet balance | 24–28 sp | Medium |
| Screen title | 20 sp | Medium |
| Wallet name | 16–18 sp | Medium |
| Transaction amount | 16 sp | Medium |
| Body | 15–16 sp | Regular |
| Secondary | 13–14 sp | Regular |
| Technical metadata | 12–13 sp | Regular |
| Button | 14–16 sp | Medium |

| Geometry | Target |
|---|---|
| Card radius | 6–8 dp |
| Button and input radius | 4–6 dp |
| Dialog radius | 8–12 dp |
| Horizontal padding | 16 dp |
| Compact spacing | 8 dp |
| Section gap | 24 dp |
| Divider | 1 dp |
| Primary button height | 48–52 dp minimum, expand for type |
| Touch targets | At least 48 dp |
| Outlined icons | 24 dp |
| App bar | 56 dp nominal |

## Interaction and privacy

Use short transitions for progress, expansion and status changes. No decorative motion or emoji controls. Optional haptics for scanning, copying, confirmation and errors. Provide accessible names and focus order. Balance hiding is global, including screen-reader output. Protect sensitive screens and recent-app previews. Keep notifications generic. Copy sensitive data only by explicit request and clear it where supported. Never log secrets.

## Compose component inventory

- Navigation: `AppScaffold`, `AppTopBar`, `NetworkIndicator`.
- Wallets: `WalletCard`, `BalanceHeader`, `BitcoinAmount`, `BitcoinAddress`, `TransactionRow`, `UtxoRow`.
- Collaboration: `ParticipantRow`, `ParticipantStatus`, `ThresholdBadge`, `PayNymRow`, `ProposalCard`.
- Controls: `PrimaryButton`, `SecondaryButton`, `DestructiveButton`, `SecureTextField`, `ConfirmationDialog`, `QrCodeView`.
- States: `StatusBanner`, `EmptyState`, `LoadingState`.

Give each component previews using synthetic data. Review default, empty, loading, error, hidden balance, large type and long identifier states.
