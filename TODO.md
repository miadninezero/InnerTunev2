# InnerTunev2 — improvement TODO

Working list from the code review of 2026-12-31. `[x]` = done on the `beta` branch.

## Beta 1 — cleanup & trust fixes (this branch)

- [x] **Real Google sign-in restored.** `LoginScreen` was a stub that wrote a fake
      "Google User" / "user@gmail.com" and never captured cookies. Restored the upstream WebView
      login (captures `innerTubeCookie` + `visitorData`, fills account name/email/handle) and made
      the Home screen check for a real cookie instead of the dummy prefs.
- [x] **ABI splits.** `libtranslate_jni.so` + `liblanguage_id_l2c_jni.so` are ~16 MB per ABI, so
      release now builds `arm64-v8a`, `armeabi-v7a`, `x86_64` splits instead of a 72 MB universal
      APK. `scripts/release.sh` verifies and publishes the two phone APKs as
      `InnerTune-<version>-<abi>.apk`.
- [x] **Dead code removed (~7.9k lines, 24 files).** Unreferenced "AI Studio" UI: Leaderboard,
      CommunityPlaylist, LibraryTab, Heatmap, MindMap, Vinyl3D, VoiceSearch
      (+ `MockVoiceSearchService`), TimeCapsule UI, HeroBanner, BottomNav, MiniPlayer,
      SessionStories, MixesAndReleases, ExploreTab, EnhancedFullPlayer, FullPlayer,
      Glassmorphic, Lyrics components, TimeCapsule service/DAO/entities, LyricsService,
      DeviceCapabilityDetector, YouTubeUrlParser.
- [x] **Repo hygiene.** Removed tracked `live_logcat.txt` (3.8 MB), `filtered_live_logs.txt`,
      `.env`, `.env.example`, `metadata.json`, orphan `innertube-resolver/package.json`;
      added ignore rules.
- [x] **CI runs the right tests.** Workflows now run `:innertube:test :kugou:test :kizzy:test
      :lrclib:test` alongside `:app:testDebugUnitTest`; live-network tests are `@Ignore`d
      (`ExoPlayerStateTest`, `RuntimeVerificationTest`, `LoggedOutSearchAndPlayTest`, Kugou `Test`).
- [x] **Backup/restore off the main thread** (`BackupRestoreViewModel` uses `viewModelScope` +
      `Dispatchers.IO`).
- [x] **LogBuffer rotation** (live log capped at 512 KB) and `Timber.DebugTree` only in debug.
- [x] **Small fixes**: `compose-animation` catalog alias pointed at `animation-graphics`;
      `TranslationHelper` truncated language tags with `substring(0..1)` (fil → fi);
      `gradlew` lost its executable bit in the fork (now 100755 again, so `./gradlew` works in CI);
      the `lint { lintConfig = file("app/lint.xml") }` path was wrong inside the app module
      (resolved to `app/app/lint.xml`, so lint ignored the project config).
- [x] **TODO.md** (this file).

## Next — P1

- [ ] **Toolchain upgrade** (as of Dec 2026): Kotlin 2.0.10 → 2.5.x, AGP 8.6 / Gradle 8.7 → 9.5.x,
      Compose 1.6.8 → 1.13.x, Material3 1.3.0-rc01 → 1.5.x, Room 2.6.1 → 2.8.x,
      Ktor 2.3.12 → 3.6.x, targetSdk 35 → 36 (Play requires 36+ since 2026-08-31; Android 17 = 37).
      Do Media3 1.4.1 → 1.11.x first (playback fixes), then Kotlin/AGP in steps.
- [ ] **Lint gate** in CI (`:app:lintDebug`) once the baseline is clean.
- [ ] **Tag-driven release workflow** (build/sign/publish from GitHub Actions). Requires release
      keystore secrets; `scripts/release.sh` currently hardcodes `/workspace/tools/...`.
- [ ] **CI scope**: run on PRs + pushes to `dev`/`beta` only, add path filters, Gradle cache tuning.
- [ ] **Restore performance**: `LibraryScanner` does per-song queries and one
      `DownloadService.sendAddDownload` broadcast per file; batch DB writes in a transaction and
      enqueue downloads once.
- [ ] **Backup hygiene**: exclude DataStore preferences (contains the InnerTube cookie) from cloud
      backup / device transfer now that real login is back.
- [ ] **Enable GitHub Issues** (templates already exist) or remove the issue templates.
- [ ] **Clean stale GitHub releases** (draft + old `v1.0.0` "Innertunev2(fixed)").
- [ ] **Testing**: add tests for LocalSyncUtil export naming, LibraryScanner, backup/restore;
      baseline profile + macrobenchmark for startup.
- [ ] **Code quality**: 14 `runBlocking`, 5 `GlobalScope` (App.kt), 53 `!!`; split the largest
      files (Items.kt 960, MusicService.kt 945, LocalPlaylistScreen.kt 914, DatabaseDao.kt 870,
      MainActivity.kt 818).
- [ ] **Piped fallback is dead** (`YouTube.pipedInstances` is never set) — remove or wire up.
- [ ] **Build docs**: add a short "Building" section (JDK 21, Android SDK 35, `./gradlew`).
