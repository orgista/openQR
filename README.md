<div align="center">

<img src=".github/assets/openqr-icon.png" alt="OpenQR icon" width="96">

# OpenQR

**A QR code reader for Meta Quest 3 and 3S. Point the headset at a code and open it.**

[![CI](https://img.shields.io/github/actions/workflow/status/orgista/openQR/ci.yml?branch=main&style=flat-square&label=CI)](https://github.com/orgista/openQR/actions/workflows/ci.yml)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/orgista/openQR/badge)](https://scorecard.dev/viewer/?uri=github.com/orgista/openQR)
[![Latest release](https://img.shields.io/github/v/release/orgista/openQR?style=flat-square)](https://github.com/orgista/openQR/releases/latest)
[![License: Apache-2.0](https://img.shields.io/badge/license-Apache%202.0-2ea44f?style=flat-square)](LICENSE)
[![Meta Horizon Store](https://img.shields.io/badge/Meta%20Horizon%20Store-live-0081fb?style=flat-square)](https://www.meta.com/experiences/openqr/1236442736226659/)

[Get it on the Meta Horizon Store](https://www.meta.com/experiences/openqr/1236442736226659/) · [Download the APK](https://github.com/orgista/openQR/releases/latest) · [Build from source](#build-from-source)

</div>

---

OpenQR reads QR codes through the Quest passthrough camera and opens what's in them. It runs in a normal window, so you can keep it next to whatever else you have open.

## How it works

- **Auto scan** is on by default and remembers your choice. While it is on and the scanner is showing, the camera looks for codes. Turn it off and the camera is off. After 10 minutes without a code it pauses until you tap Resume. Confirmations and error screens also wait for a tap.
- **One web link** alone in view opens by itself once it has been steady for a moment. App links wait for a tap, and Wi-Fi and Bluetooth codes ask first.
- **Several different codes** in view open nothing by themselves. The Scanned list shows up to six, and the camera view adds a button next to each where there is room. Pick the one you want.
- A code that has opened does not open again by itself until the scanner has seen it gone for about 30 seconds. To open it again sooner, tap it in the list.
- **Compact window:** the minimize button turns OpenQR into a small bar of icons that keeps scanning beside your other windows. Nothing opens from it without a tap.

## What it opens

- **Websites** open in your browser, or in an installed app that claims that site's links.
- **YouTube links** play in YouTube VR when it's installed, 360° videos included.
- **Meta Horizon Store links** open the app's page in the Store.
- **Matterport tours** open in the browser with the tour starting, ready for VR.
- **App deep links** (`myapp://anything`) open the app that declares that scheme, after you tap.
- **Wi-Fi codes** (`WIFI:` open, WPA/WPA2 and WPA3, hidden networks too): after you confirm, the headset's own "Save this network?" screen saves the network, and the headset connects as usual. If that screen isn't available, OpenQR offers to copy the password and open Wi-Fi settings.
- **Bluetooth codes** show the device's name (or address) and open Bluetooth settings, where you pick it and pair.

Close whatever it opened and you're back at the scanner. OpenQR refuses scripts, files and `intent:` links. Contacts, plain text and enterprise or WEP Wi-Fi codes show as unsupported.

### For developers

Put any of these in a QR code:

```
myapp://anything
https://yoursite.com/page
https://www.youtube.com/watch?v=VIDEO_ID
https://www.meta.com/experiences/APP_ID/
https://my.matterport.com/show/?m=MODEL_ID
```

A deep link needs an intent filter with the `BROWSABLE` category in your app's manifest. OpenQR asks the user to tap before it opens a deep link, so a code can't start an action in another app on its own. A website opens in your app, without a tap, when your app is the one installed app that claims its links (a verified App Link).

## Install

**Meta Horizon Store:** [OpenQR on the Meta Horizon Store](https://www.meta.com/experiences/openqr/1236442736226659/). This is the easiest way, and it keeps the app updated.

**Sideload:** download `openqr-quest-v*.apk` from the [latest release](https://github.com/orgista/openQR/releases/latest) and install it with your headset in developer mode:

```bash
adb install -r openqr-quest-v1.1.0.apk
```

The release APK is the same signed file we upload to the Store. Check it against `SHA256SUMS` in the release.

## Compatibility

| Device | Minimum | Notes |
| --- | --- | --- |
| Meta Quest 3 | Horizon OS v74, Android API 34 | Passthrough camera access required |
| Meta Quest 3S | Horizon OS v74, Android API 34 | Passthrough camera access required |

OpenQR asks for the standard `CAMERA` permission and the Horizon OS `HEADSET_CAMERA` permission. It needs Meta's Passthrough Camera API, which Quest 2 and Quest Pro don't have.

## Build from source

Prerequisites: Android SDK 36 and the Gradle wrapper in this repo. Gradle runs on JDK 21 (it can download one) and builds Java 17 bytecode.

```bash
git clone https://github.com/orgista/openQR.git
cd openQR
./gradlew assembleQuestDebug
```

| Command | Description |
| --- | --- |
| `./gradlew assembleQuestDebug` | Quest debug APK at `app/build/outputs/apk/quest/debug/`, installs as `com.orgista.openqr.debug` |
| `./gradlew assembleQuestManaged` | Minified, release-style APK signed with the debug key, installs beside the Store app as `com.orgista.openqr.debug` |
| `./gradlew assemblePlayDebug` | Phone and tablet build |
| `./gradlew testQuestDebugUnitTest` | Unit tests |
| `./gradlew lintQuestManaged` | Lint |

Release builds need your own signing key, passed through the `OPENQR_KEYSTORE_FILE`, `OPENQR_KEYSTORE_PASS`, `OPENQR_KEY_ALIAS` and `OPENQR_KEY_PASS` environment variables. To sign on another machine, build with `./gradlew -PopenqrUnsignedRelease=true assembleQuestRelease` and sign `app-quest-release-unsigned.apk` there with `apksigner` (APK Signature Scheme v2).

The Quest emulator image is arm64; on an Apple silicon Mac the Android emulator runs it natively. The camera view of the emulator can show a still image (`-camera-back imagefile:code.png`), which is enough to test decoding and the screens. Passthrough itself needs a headset.

## Privacy

OpenQR has no internet permission, no account and no analytics, and it never contacts us. It reads camera frames on the headset to find codes and discards each frame once it is read; the optional camera view shows them only inside the OpenQR window. It keeps no scan history: codes are held in memory only while OpenQR needs them and are never written to storage. It saves three settings on the headset (Auto scan, camera view, compact window). Release builds log warnings and errors to the headset's system log, never code contents.

When a code opens, OpenQR passes it to whatever handles it: a link to the browser or the app that owns it, a Wi-Fi network name and password to the headset's own Wi-Fi screen (after you confirm), or the password to the clipboard if you tap Copy password. Bluetooth names and addresses are only shown to you; Bluetooth settings does the pairing.

## Releases

Downloads live on the [Releases page](https://github.com/orgista/openQR/releases): the signed APK (`openqr-quest-vX.Y.Z.apk`).
The release APK is built on our build Mac, signed on the machine that holds the release key, and published here. Store builds on the [Meta Horizon Store](https://www.meta.com/experiences/openqr/1236442736226659/) use the same version numbers as the APKs here.

- **Versions** follow [Semantic Versioning](https://semver.org/): `vMAJOR.MINOR.PATCH`. A version with a
  suffix (`v1.4.0-beta.1`) is a pre-release and is marked as one.
- **Cadence:** we ship when a change is ready, and at least one maintenance release a month while the project
  is in active development. Security fixes ship within 7 days of a confirmed report.
- **Every release** has a [CHANGELOG](CHANGELOG.md) entry (the release notes are taken from it), a `SHA256SUMS` file for the uploaded files, and GitHub attestations for them once the release workflow has run.
- **Support:** only the latest release gets fixes. Please update before reporting a bug.

Check a download before installing it:

```bash
shasum -a 256 -c SHA256SUMS --ignore-missing
gh attestation verify openqr-quest-v1.1.0.apk --repo orgista/openQR
```

**Maintainers:** add the version's section to `CHANGELOG.md`, build and sign the release, then publish with

```bash
scripts/ship-github --publish X.Y.Z path/to/openqr-quest-vX.Y.Z.apk
```

from a checkout of the commit it was built from. The script refuses an APK that is not the signed Quest build of that version, tags `vX.Y.Z`, uses the CHANGELOG section as the notes and uploads the files with `SHA256SUMS`. Re-running it
replaces assets with the same name; pass the complete set of files again, and re-run the attestation workflow after. Full policy: [orgista release process](https://github.com/orgista/.github/blob/main/RELEASING.md).

## Contributing

Issues and pull requests are welcome. Keep changes small and say how you tested them on a headset.

## License

[Apache 2.0](LICENSE). Third-party notices are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

---

<p align="center">
  <a href="https://orgista.com">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset=".github/assets/orgista-mark-dark.svg">
      <img alt="Orgista" src=".github/assets/orgista-mark-light.svg" width="40">
    </picture>
  </a>
  <br>
  Made by <a href="https://orgista.com">Orgista</a>. More apps at <a href="https://github.com/orgista">github.com/orgista</a>.
</p>
