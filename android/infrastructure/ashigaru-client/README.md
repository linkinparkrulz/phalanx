# Ashigaru's client code

136 Java files from Ashigaru Mobile 1.2.0 (`soroban-client-java`, `extlibj` and `bitcoinj`, as bundled inside the app), **unchanged**.
They hold what Ashigaru's collaborative transactions use to exchange messages: BIP47 payment codes, the encryption between
two of them, and the calls to a Soroban server. Everything that knows about Cahoots was left out.

Don't edit these files. Phalanx's own code around them is in `../soroban`.

| Part | Files | Used for |
|---|---|---|
| `com/samourai/soroban` | 7 | `RpcClient`, `RpcMode`, `SorobanEncrypter`, `SorobanMessageWithSender` |
| `com/samourai/{wallet,http,...}` and others from extlibj | 58 | `PaymentCode`, `BIP47Wallet`, `Bip47EncrypterImpl`, `CryptoUtil` and what they need |
| `org/bitcoinj` | 71 | Keys and address formats that extlibj needs |

## Is it the real thing?

The source came from a zip that the project's owner supplied, because Ashigaru's own site is reachable only over Tor. Its Git server was
[broken into on 5 November 2026](https://ashigaru.rs/news/security-notice-2026-11-12), so on 2026-12-27 it was compared with older,
independent copies on GitHub:

| Part | Compared with | Result |
|---|---|---|
| soroban-client-java | Archive-Samourai-Wallet/soroban-client-java | 7 of 7 identical |
| extlibj | Archive-Samourai-Wallet/extlibj | 56 of 58 identical. The differences in `MyTransactionOutPoint` and `Util` were read: small helpers |
| bitcoinj | Samourai-Wallet/bitcoinj, from 2018 to 2019 | 36 of 71 identical. The changes to the 5 files that handle keys were read: a newer BouncyCastle. **The other 30 changed files weren't read** |

A search of all 136 for network access, starting programs and loading code found only bitcoinj's optional native library, which isn't
included, and its logging setup. Ashigaru's PGP signature hasn't been checked.

## License

Ashigaru Mobile and extlibj are GPLv3 (`LICENSE`). The original soroban-client-java is AGPLv3 on GitHub, and bitcoinj is Apache 2.0
(`LICENSE-bitcoinj`). So an app that contains this code can only be given to others with its source, under a license that fits GPLv3
and AGPLv3. Phalanx has no license yet. That decision is open.
