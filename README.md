# InnerTune-V2

<img src="https://raw.githubusercontent.com/miadninezero/InnerTunev2/dev/app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" height="72">

A Material 3 YouTube Music client for Android

[![Latest release](https://img.shields.io/github/v/release/miadninezero/InnerTunev2?include_prereleases)](https://github.com/miadninezero/InnerTunev2/releases/latest)
[![License](https://img.shields.io/github/license/miadninezero/InnerTunev2)](https://www.gnu.org/licenses/gpl-3.0)
[![Downloads](https://img.shields.io/github/downloads/miadninezero/InnerTunev2/total)](https://github.com/miadninezero/InnerTunev2/releases)

[<img src="https://github.com/machiav3lli/oandbackupx/blob/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" alt="Get it on GitHub" height="80">](https://github.com/miadninezero/InnerTunev2/releases/latest)

## Features

- Play songs from YT/YT Music without ads
- Background playback
- Search songs, videos, albums, and playlists from YouTube Music
- Login support
- Cache and download songs for offline playback
- Synchronized lyrics
- Lyrics translator
- Skip silence
- Audio normalization
- Adjust tempo/pitch
- Dynamic theme
- Android Auto support
- Personalized quick picks
- Discord Rich Presence support

## What's New in this Custom Version
This fork includes several critical bug fixes and powerful new features aimed at stability and local music backup:
- **YouTube Playback Fix:** Resolved the "unsupported device", "no stream" and mid-song `403` errors with a VISIONOS-first InnerTube client chain (`VISIONOS → IOS_PRODUCER → IOS → ANDROID_VR`), stream-URL validation before playback, and automatic recovery when YouTube asks for a bot check or refuses every stream URL.
- **Search "All" Tab Fix:** Fixed the infinite loading spinner when searching for songs in the "All" tab by bypassing YouTube's structurally unreliable JSON response and routing searches to the stable "Songs" API.
- **Direct Local Sync & Export:** Whenever you download a song, the audio file (in its real format: `.webm` for Opus, `.m4a` for AAC) and its `.lrc` lyrics are automatically exported to your phone's public `Download/InnerTune/` folder.
- **One-Tap Library Restoration:** If you ever uninstall and reinstall the app, go to **Settings > Backup & restore > Restore library from folder** and pick `Download/InnerTune` (or `Download`). Restore now reads files saved by older versions too (`.m4a`, `.webm`, `.opus`, `.oga`, `.mka`, nested folders and different `[id]` filename styles), rebuilds the library, lyrics and downloaded filter, and plays the existing files offline without re-downloading.
- **Notification 5-second skip:** The media notification now has rewind-5 and forward-5 buttons.
- **Fork branding:** About shows **miad**, links point at this repository, and the "new version available" check reads `miadninezero/InnerTunev2` releases.
- **Manual update check + reliable restore (v0.5.13):** Settings has a **Check for updates** action that queries GitHub immediately. Folder restore runs as a foreground service with progress notification instead of being cancelled when you leave the screen, and download exports are serialized/cleaned up to avoid duplicate files.
- **Storage cleanup (v0.5.13):** **Settings > Storage > Clean up storage** removes leftover duplicate copies of downloaded songs and lyrics from `Download/InnerTune` and frees the space.
- **No duplicate exports after reinstall (v0.5.14):** if `Download/InnerTune` already holds a song's file (e.g. after restoring a `.backup` or reinstalling), the export detects MediaStore's renamed copy and skips it instead of leaving `Song (1).webm` behind.
- **Update check fix (v0.5.15):** the app reads its version from the installed package instead of the build-time constant, so it no longer offers an update for a version it already runs; the check also handles GitHub errors and prefixed release names.
- **Playback recovery (v0.5.16):** added YouTube's `IOS_PRODUCER` client as a fallback (plain m4a stream URLs, no proof-of-origin token required) and refresh the visitorData once when YouTube answers OK but every stream URL fails validation — fixes `Source error (2004): Response code: 403` when VISIONOS or the stored visitorData is refused.
- **Player recovery + error UX (v0.5.17):** a mid-song refused/expired stream URL is re-resolved automatically (up to twice) and resumes at the same position, with the retry budget reset on track change, manual retry or recovery; the player error screen now shows a short "Couldn't play this track — tap to retry" instead of the raw error; the app reads its version solely from the installed package; releases use `scripts/release.sh` (build, verify manifest/signature, publish, confirm latest).

## Screenshots

<p float="left">
  <img src="https://raw.githubusercontent.com/z-huang/InnerTune/dev/fastlane/metadata/android/en-US/images/phoneScreenshots/01.png" width="200" />
  <img src="https://raw.githubusercontent.com/z-huang/InnerTune/dev/fastlane/metadata/android/en-US/images/phoneScreenshots/02.png" width="200" />
  <img src="https://raw.githubusercontent.com/z-huang/InnerTune/dev/fastlane/metadata/android/en-US/images/phoneScreenshots/03.png" width="200" />
</p>
<p float="left">
  <img src="https://raw.githubusercontent.com/z-huang/InnerTune/dev/fastlane/metadata/android/en-US/images/phoneScreenshots/04.png" width="200" />
  <img src="https://raw.githubusercontent.com/z-huang/InnerTune/dev/fastlane/metadata/android/en-US/images/phoneScreenshots/05.png" width="200" />
</p>

> [!WARNING]
>
>If you're in a region where YouTube Music is not supported, you won't be able to use this app
***unless*** you have a proxy or VPN to connect to a YTM supported region.

## FAQ

### Q: How to scrobble music to LastFM, LibreFM, ListenBrainz or GNU FM?

Use other music scrobbler apps. I
recommend [Pano Scrobbler](https://play.google.com/store/apps/details?id=com.arn.scrobble).

### Q: Why InnerTune isn't showing in Android Auto?

1. Go to Android Auto's settings and tap multiple times on the version in the bottom to enable
   developer settings
2. In the three dots menu at the top-right of the screen, click "Developer settings"
3. Enable "Unknown sources"

## Translation

If you'd like to help translate InnerTune, check out [our project in Weblate!](https://hosted.weblate.org/engage/innertune/)

> [!TIP]
> Preferably do not use pull requests/modify files yourself, if you can. Prefer Weblate when possible. 
> Doing so may cause merging issues, and may end up becoming unmergeable.
> It's also likely that other people have also gone and helped with the translation process of the language you want to update, but it hasn't been merged yet.

[![Translation status](https://hosted.weblate.org/widget/innertune/multi-auto.svg)](https://hosted.weblate.org/engage/innertune/)

Thank you for helping make InnerTune more accessible to people *worldwide!*

## Donate

If you like InnerTune, you're welcome to send a donation. Donations will support the development,
including bug fixes and new features.

<a href="https://liberapay.com/zionhuang"><img src="https://raw.githubusercontent.com/z-huang/InnerTune/dev/assets/liberapay.png" alt="Liberapay" height="60" ></a>
<a href="https://www.buymeacoffee.com/zionhuang"><img src="https://raw.githubusercontent.com/z-huang/InnerTune/dev/assets/buymeacoffee.png" alt="Liberapay" height="60" ></a>

## Credit

I want to give credit to [vfsfitvnm/ViMusic](https://github.com/vfsfitvnm/ViMusic) for being an
example of Jetpack Compose music player. It helped me a lot on my way to learn Compose and
Android development.

## Disclaimer

This project and its contents are not affiliated with, funded, authorized, endorsed by, or in any
way associated with YouTube, Google LLC, Innertune Media Inc., or any of its affiliates and
subsidiaries.

Any trademark, service mark, trade name, or other intellectual property rights used in this project
are owned by the respective owners.
