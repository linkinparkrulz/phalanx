# App lock and QR codes

In Yumitori Testnet since 0.12.0. Scanning is also in the messages test app, which shares those pages. None of this has
been independently reviewed.

## App lock

A PIN of six digits, off until its owner sets one in **Settings > App lock**.

- **When it asks:** whenever the app starts, and when someone comes back after a minute or more. The minute leaves time to
  share a card, choose a backup file or look at another app. A phone that lies open with the app on screen stays open.
- **After a start, nothing is opened before the PIN is right.** No profile or wallet is read, and Tor doesn't start.
- **Later, the app goes on working behind the lock.** It listens for messages and sends payments that everybody has approved.
- **Wrong tries:** five are free. Then each one has to wait, 30 seconds at first and twice as long each time, up to an
  hour. A try is counted before it is checked, so closing the app gains nothing. The wait follows the time since the phone was
  switched on, so setting the clock doesn't shorten it. Nothing is ever deleted.
- **Forgotten:** nobody can reset it. The way back is to delete the app's storage and restore the backup. The PIN isn't in the backup.
- **Recent apps:** Android 13 and later show no picture of the app there while it has a PIN. On older ones, **Block screenshots** does that.

`AppLock` keeps only a salted PBKDF2 hash, in a file encrypted with a key that can't leave the phone. If that file can't be
read, the app stays shut.

**What it isn't:** the PIN encrypts nothing. The files are encrypted with Android's Keystore either way. It stops someone who
picks up an unlocked phone, and not someone who has taken over Android itself.

## QR codes

| Page | Scans | Shows |
|---|---|---|
| Choose a Dojo | The pairing code in Dojo's maintenance tool | |
| Choose a Soroban | Someone's card, or an onion address | |
| Add a person | A card, or a payment code such as Ashigaru shows | |
| My card | | The card, the same text that **Share** sends |
| My PayNym | | The payment code |
| Send | A testnet address, or a `bitcoin:` link with its amount | |
| Receive | | The address |

- The scanner ignores codes that the page has no use for, and says so.
- A `bitcoin:` link that requires something the app doesn't know (`req-` in BIP21) is refused, as are addresses for real Bitcoin.
- ZXing reads the picture on the phone, and CameraX supplies it. Neither needs Google's services. No picture is kept or sent.
- Android asks for the camera the first time. Pasting works without it.

## Tests

| What | Where |
|---|---|
| Waiting, restarts, damage, and the minute away | `AppLockTest` |
| Setting, changing and turning off the PIN; a scanner on each page; codes that the app shows | `ScreensTest` |
| Turned, grainy and light-on-dark pictures as large as a Dojo's pairing code | `CodeReaderTest` |
| Payment links | `PaymentRequestTest` |
| The Keystore and camera of Android 8 and 15 | `LockAndCameraTest` |

## Not done yet

- A fingerprint in place of the PIN.
- The PIN again before approving a payment.
- Scanning on a real phone. It has worked with the camera of an Android 8 emulator, from the picture to the connection.
- An independent review.
