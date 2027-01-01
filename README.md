# InnerTune-V2

<img src="https://raw.githubusercontent.com/miadninezero/InnerTunev2/dev/app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" height="72">

A Material 3 YouTube Music client for Android — a fixed fork of [InnerTune](https://github.com/z-huang/InnerTune).

[![Latest release](https://img.shields.io/github/v/release/miadninezero/InnerTunev2?include_prereleases)](https://github.com/miadninezero/InnerTunev2/releases/latest)
[![License](https://img.shields.io/github/license/miadninezero/InnerTunev2)](https://www.gnu.org/licenses/gpl-3.0)
[![Downloads](https://img.shields.io/github/downloads/miadninezero/InnerTunev2/total)](https://github.com/miadninezero/InnerTunev2/releases)

[<img src="https://github.com/machiav3lli/oandbackupx/blob/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" alt="Get it on GitHub" height="80">](https://github.com/miadninezero/InnerTunev2/releases/latest)

## What's fixed in this fork

**Playback**
- Fixed `unsupported device`, `no stream` and mid-song `403` errors with a VISIONOS-first client chain (`VISIONOS → IOS_PRODUCER → IOS → ANDROID_VR`); stream URLs are validated before playback.
- A refused or expired stream is re-resolved automatically (up to 2 retries per track) and resumes at the same position; a bot check triggers a fresh `visitorData`.
- Failed playback shows "Couldn't play this track — tap to retry" instead of the raw error.
- The "All" search tab no longer gets stuck on a spinner.

**Login**
- Real Google WebView sign-in restored (captures cookies and account info).

**Downloads, backup & restore**
- Downloads are exported in their real format (`.webm` Opus / `.m4a` AAC) along with `.lrc` lyrics to `Download/InnerTune/`.
- *Settings → Backup and restore → Restore library from folder* rebuilds the library, lyrics and Downloaded filter from exported files — including files from older versions and nested folders — and plays them offline without re-downloading. It runs as a foreground service with a progress notification.
- Duplicate copies renamed by MediaStore (`Song (1).webm`) are skipped; *Settings → Storage → Clean up storage* removes leftovers.
- Backup and restore no longer block the main thread.

**App**
- *Settings → Check for updates* queries GitHub; the installed version is read from the package, so it never offers an update you already have.
- Fork branding: About shows **miad**, links and update checks point at `miadninezero/InnerTunev2`.
- Media notification has rewind-5 and forward-5 buttons.
- Per-ABI APKs (`arm64-v8a`, `armeabi-v7a`); unused AI Studio/TimeCapsule code removed; CI runs every module's unit tests (live-network tests skipped).

## Install

Download the APK for your phone from [Releases](https://github.com/miadninezero/InnerTunev2/releases/latest):

| File | Device |
| --- | --- |
| `InnerTune-<version>-arm64-v8a.apk` | most phones |
| `InnerTune-<version>-armeabi-v7a.apk` | older 32-bit devices |

> [!IMPORTANT]
> **v0.5.17 is signed with a new key.** If you have v0.5.16 or older installed, uninstall it once before installing this update (Android refuses to update an app signed with a different key). Songs in `Download/InnerTune` stay on the phone — restore them from *Settings → Backup and restore* after reinstalling.

## Features

- Ad-free playback from YouTube Music, background playback
- Search songs, videos, albums and playlists
- Login support, personalized quick picks
- Offline cache and downloads, synchronized lyrics, lyrics translator
- Skip silence, audio normalization, tempo/pitch control
- Dynamic theme, Android Auto, Discord Rich Presence

> [!WARNING]
> In regions where YouTube Music isn't available, the app needs a VPN or proxy.

## Build

Requires JDK 21 and Android SDK 35:

```bash
./gradlew assembleRelease
```

Release builds are signed when `keystore.properties` exists in the repo root (or the `RELEASE_KEYSTORE_*` / `RELEASE_KEY_*` env vars are set); otherwise the APK is unsigned. `scripts/release.sh` builds, verifies and publishes a release with the `gh` CLI.

## Credits

Based on [InnerTune](https://github.com/z-huang/InnerTune) by zionhuang, inspired by [ViMusic](https://github.com/vfsfitvnm/ViMusic).

## Disclaimer

This project and its contents are not affiliated with, funded, authorized, endorsed by, or in any way associated with YouTube, Google LLC, Innertune Media Inc., or any of its affiliates and subsidiaries.

Any trademark, service mark, trade name, or other intellectual property rights used in this project are owned by the respective owners.
