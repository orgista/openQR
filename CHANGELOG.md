# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/). `scripts/release-github` uses the section for a
version as that release's notes.

## Unreleased

## 1.1.0 - Unreleased

A new scanner screen, built with Meta's Horizon OS UI Set, and support for Wi-Fi and Bluetooth codes.

### Added

- **Auto scan.** One switch, on by default, that replaces the Scan button. While it is on and the scanner is
  showing, OpenQR looks for codes. It pauses after 10 minutes without a code; Resume starts it again.
- **Several codes at once.** The Scanned list shows up to six different codes, and with the camera view on, each
  gets a button next to it where there is room. You pick the one to open. A code stays in the list for 8 seconds
  after it leaves view, so the list does not jump around.
- **Wi-Fi codes.** OpenQR asks first, then hands the network to the headset's own "Save this network?" screen.
  Open, WPA/WPA2 and WPA3 codes are supported, hidden networks too. Where that screen is not available, OpenQR
  offers to copy the password and open Wi-Fi settings.
- **Bluetooth codes.** OpenQR shows the device name (or its address) and opens Bluetooth settings, where you pair it.
- **Compact window** on Meta Quest: a small bar with icons that keeps scanning beside whatever else you have open.
  Nothing opens from it without a tap.

### Changed

- One web link alone in view opens by itself once it has been steady for a moment. With two or more different
  codes in view, nothing opens until you pick one.
- After a code opens, it does not open again by itself until the scanner has seen it gone for about 30 seconds.
  Tapping it in the list opens it sooner.
- App deep links (`myapp://...`) always wait for a tap, like a phone camera. Websites, YouTube and Meta Horizon
  Store links still open by themselves.
- The camera runs only while OpenQR is scanning. Turning Auto scan off or pausing turns the camera off.
- The 30-second repeat guard keeps only a fingerprint of the last codes opened, never their contents.
- Website names too long for their label are cut from the front, keeping the end, which names whose site it
  is: on a button, `login.bank.com.example.net` shows as `….example.net`.
- Names from Wi-Fi and Bluetooth codes are shown without hidden text-direction characters.
- Primary buttons in the full window and the Auto scan row are at least 60dp tall, as Meta's Horizon OS design
  requirements ask.

### Fixed

- Websites that an installed app claims, such as YouTube links, no longer show "No app can open this".
- Deep links written as a bare scheme (`myapp://`) are no longer rejected.
- Buttons on the camera view no longer cover other codes or each other.
- Links with a space, `|`, `{}` or a bare `%` in them open, as they do with a phone camera. Links that carry
  another address in their path (`web.archive.org/web/2020/https://...`) open unchanged.
- Website names with letters such as `ß` open the same site a browser opens (`faß.de`, not `fass.de`).
- Closing the camera question without an answer no longer counts as a refusal: OpenQR can ask again.

### Build

- Jetpack Compose and Meta UI Set replace the View-based screen. Kotlin 2.4, Android Gradle Plugin 9.5.
- Release builds are minified and resource-shrunk with R8. The Quest APK is arm64 only and declares
  `installLocation="auto"` and the store device targets `quest3+` (Quest 3 family and future devices).
- New Gradle property `-PopenqrUnsignedRelease=true` builds an unsigned release APK, so the release key can stay
  on the machine that signs it.
- CI also builds the minified `managed` variant and runs lint.
- `scripts/ship-github` accepts only the signed Quest build and tags the commit it was built from. The release
  attestation refuses files that are missing from `SHA256SUMS`.

## 1.0.60 - 2026-10-14

See the [v1.0.60 release notes](https://github.com/orgista/openQR/releases/tag/v1.0.60).
