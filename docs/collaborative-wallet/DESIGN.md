**Design system — Sentinel greys and blue**

Use Sentinel as the primary layout reference for accounts, balances and history. Take visual restraint and technical typography from Ashigaru, and coin control and collaboration patterns from Samourai. Use original branding, assets and icons. The screens on [sentinel.watch](https://sentinel.watch/) are the look to aim for, with Sentinel's greys and our blues.

## Logo and top bar

- The logo is a samurai archer drawing a bow, cropped at the knees by the circle: a solid `#101419` silhouette on `#006FFD`, with no outlines. That blue is only for the logo and the archer pictures below, not an interface colour.
- The logo is the menu button, at the top left.
- A connection icon in Sentinel's style sits at the top right and opens Network. Do not use a globe.
- Do not put an eye icon in the top bar. Hiding balances is in Settings.

## Character

Dark, compact, functional and readable. Use flat surfaces, subtle separators and minimal elevation. Let blue guide attention. Rough visual distribution: 65% grey background, 25% darker grey header and bars, 7% blue, 3% status colours. No decorative gradients, oversized cards, pill-heavy controls, promotional screens or unnecessary animation. Use a custom Material 3 theme; disable wallpaper colours and excessive tinting.

## Archery

- The welcome screen shows the whole archer on the logo's blue, above the name.
- A faint pattern of arrow feathers lies behind the name and the accounts header. Nothing has to be read from it.
- Each approval that a payment needs is an arrow: grey until it is given, then blue. A name and a status in words stand beside it. When only the proposer's phone knows, the arrow stays grey and says "Unknown".
- A sent payment shows its arrows in flight while it waits for a block, and in the target once it is in one. The same is said in words below. This is the only motion, it lasts under a second, and it follows Android's setting for animations.
- Amounts, addresses, fees, warnings and the Refuse and Approve buttons stay plain.

## Palette

The [Compose palette](samples/AppColors.kt) contains the same tokens. Values are proposals, not accessibility certification. Check every foreground/background combination before shipping. Use text or icons with colour for every status.

| Token | Hex | Role |
|---|---|---|
| Ink | `#101419` | QR codes, logo figures, text on light blue |
| Charcoal | `#202020` | Header, balance and bottom bar |
| Graphite | `#272727` | Drawer and dialogs |
| Grey | `#2D2D2D` | App background and rows |
| LightGrey | `#3A3A3A` | Notices, menus and disabled buttons |
| Feather | `#282828` | Pattern in the header |
| LogoBlue | `#006FFD` | Behind the archer only |
| Divider | `#464646` | Dividers |
| Outline | `#7A7A7A` | Button and field outlines |
| ArcticBlue | `#5A9FD4` | Primary accent |
| IceBlue | `#82BCE8` | Active elements |
| DeepBlue | `#28618F` | Primary button background |
| SlateBlue | `#233D53` | Selected navigation |
| TextPrimary | `#EAEAEA` | Balances and primary text |
| TextSecondary | `#BAB9B9` | Secondary labels |
| TextMuted | `#9E9E9E` | Supporting information |
| TextDisabled | `#7A7A7A` | Disabled text only |
| White | `#FFFFFF` | Button labels |
| Success | `#64B58A` | Received, connected, confirmed |
| Warning | `#D5A458` | Pending or awaiting action |
| Error | `#E07676` | Errors and destructive actions |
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
- Wallets: `WalletCard`, `AccountRow`, `BalanceHeader`, `BitcoinAmount`, `BitcoinAddress`, `TransactionRow`, `UtxoRow`.
- Collaboration: `Pepehash`, `ParticipantRow`, `ParticipantStatus`, `ThresholdBadge`, `PayNymRow`, `ProposalCard`.
- Controls: `PrimaryButton`, `SecondaryButton`, `DestructiveButton`, `SecureTextField`, `ConfirmationDialog`, `PinDots`, `PinPad`, `QrCode`, `QrCodeView` (the demo's, which can't be scanned). `ScanButton` and `ScanIcon` are in `features/phone`, because they need the camera.
- States: `StatusBanner`, `EmptyState`, `LoadingState`.

Give each component previews using synthetic data. Review default, empty, loading, error, hidden balance, large type and long identifier states.
