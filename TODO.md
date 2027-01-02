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

## Beta 2 — engineering (this branch)

- [x] **Media3 upgraded 1.4.1 → 1.10.1** (compileSdk 36, buildTools 36.0.0). Media3 1.11.x pulls
      kotlin-stdlib 2.2.10 and fails against this repo's Kotlin 2.0.10 compiler, so 1.10.1 is the
      newest drop-in; 1.11.x moves with the Kotlin 2.2+/AGP 9 toolchain upgrade below.
- [x] **Restore batching.** `LibraryScanner` probes files outside the DB, writes every song
      (plus artists/maps/lyrics) in one transaction via `MusicDatabase.transactionBlocking`, and
      queues downloads in-process with `DownloadManager.addDownload` + one `sendResumeDownloads`
      instead of one service broadcast per song.
- [x] **Backup hygiene.** `backup_rules.xml` + `data_extraction_rules.xml` exclude `./datastore`
      (the DataStore file holding `innerTubeCookie`) from cloud backup and device transfer.
- [x] **In-app updates.** `Updater` fetches the release JSON, picks the APK for the device ABI
      (`selectApkAsset`, unit-tested), downloads via OkHttp to `cacheDir/updates`, verifies the
      APK package name + signing certificate against the installed app, then commits a
      `PackageInstaller` session (`REQUEST_INSTALL_PACKAGES`, `UpdateInstallReceiver`). Settings
      offers "Download & install" with "Open release" as fallback.
- [x] Version bumped to 0.5.18 (34) with changelog `34.txt`.

## Beta 0.6.0 — toolchain upgrade (this branch)

- [x] **Toolchain upgraded.** Kotlin 2.0.10 → 2.5.0, AGP 8.6.0 → 9.5.3 with built-in Kotlin (the
      `kotlin-android` plugin, `kotlinOptions` and `android.enableJetifier` are gone; `kotlin-jvm`
      modules still use KGP), Gradle 8.7 → 9.6, KSP 2.0.10-1.0.24 → 2.3.16, Compose 1.6.8 →
      1.13.1, Material3 1.3.0-rc01 → 1.5.0, Room 2.6.1 → 2.8.5, Hilt 2.51.1 → 2.61, Ktor
      2.3.12 → 3.6.3, Media3 1.10.1 → 1.11.2, targetSdk 35 → 36, compileSdk 36 → 37.2
      (AndroidX 2026 releases require API 37.1+; AGP 9.5 supports up to API 37).
      Libraries bumped: Activity 1.13.1, Lifecycle 2.11.1, Navigation 2.10.2, DataStore 1.3.0,
      Hilt Navigation 1.4.0, Coil 2.7.0, Reorderable 2.5.1, Shimmer 1.5.0, Palette 1.1.0,
      DocumentFile 1.1.0, Concurrent Futures 1.3.0, Annotation 1.11.0, Desugar JDK Libs 2.1.5,
      Robolectric 4.19, AndroidX Test 1.7.0/1.3.0, coroutines 1.11.0, kotlinx-serialization 1.11.0.
- [x] **Ktor 3 + Material3 1.5 source fixes.** `BrotliEncoder` ported to
      `io.ktor.util.ContentEncoder` / `ContentEncodingConfig.customEncoder`; `IconButtonTokens`
      and `MotionTokens` (removed from Material3's public API) replaced with their literal values
      (40dp icon button state layer, 300ms + cubic-bezier(0.4, 0, 0.2, 1)).
- [x] **Hilt 2.61 metadata workaround.** Kotlin 2.5 emits metadata 2.5.0 but Hilt's javac
      processor bundles `kotlin-metadata-jvm` 2.3.21 (max 2.4.0); `hiltAnnotationProcessor*`
      classpaths force `kotlin-metadata-jvm:2.5.0`.
- [x] Version bumped to 0.6.0 (35) with changelog `35.txt` (never released — superseded by 0.6.1 below).
- [x] **Squiggly slider ported to Material3 1.5.** `me.saket.squigglyslider:squigglyslider:1.0.0` (last
      release) called Material3 1.3's removed `Slider(value, …, thumb, track)` overload, so opening the
      player with the Squiggly slider style crashed with `NoSuchMethodError`. Replaced the dependency
      with an in-app `ui/component/SquigglySlider.kt` on the Material3 1.5 `SliderState` API (same
      thumb/track drawing and drag animation); dependency removed.
- [x] **Crash logging / diagnostics.** `App` installs an uncaught-exception handler that writes the
      stack trace to the live log; "Export logs" now also includes the on-disk live log (crash traces,
      MusicService player errors). This is how the slider crash was traced.
- [x] **Logging upgrade.** `Timber` tree `LoggingTree` persists every log call (INFO+ in release,
      VERBOSE+ in debug) to rotating files in `filesDir/logs` (`current.log` + `.1`/`.2`, 512 KB
      each, kept across restarts/crashes); `reportException` and MusicService/playback logs now go
      through Timber (single entry instead of logcat + manual file write); log export adds
      app/device metadata and includes all rotated logs.
- [x] **Squiggly slider drag fix** (0.6.1 (39)): Material3 1.5 `Slider` calls `onValueChange`
      instead of updating `SliderState.value`, so the custom slider must write
      `sliderState.value = it` itself; also keyed the state on `valueRange` (SliderState fixes its
      trackRange at creation) and shortened the drag-flatten animation to 150 ms.
- [x] **Removed the dead frosted-blur setting.** Appearance → "Enable premium frosted blur"
      and the "Frosted blur style" dropdown (Frosted / Liquid (iOS)) had no implementation
      anywhere in the app — `premiumBlur`/`blurType` were only read by the settings UI itself and
      no blur/`RenderEffect` existed. Removed the switch, the dropdown, `PremiumBlurKey`,
      `BlurTypeKey`, the `BlurType` enum and the five strings.
- [x] **Notification controls fix** (0.6.1 (41)): Media3 1.11's default `MediaSession.Callback.onConnect`
      returns an empty-command sentinel (`sessionExtras[BUNDLE_KEY_NOT_IMPLEMENTED]=true`) that only
      the library interprets before deferring to `onConnectAsync`; the callback reused
      `super.onConnect()`'s empty `availablePlayerCommands`, so the media notification controller had
      no play/pause/next commands and notification button taps were rejected. `onConnect` now builds
      `ConnectionResult.AcceptedResultBuilder(session, controller)` (trust-aware defaults: trusted
      controllers get `DEFAULT_PLAYER_COMMANDS`, untrusted read-only) and adds the custom commands.
- [x] **Partial-cache playback fix** (0.6.1 (42)): the data-source resolver treated a song as cached
      when `isCached(key, position, 1)` was true - i.e. as soon as any cached bytes covered the
      request start (partially played/preloaded track, interrupted download, evicted tail). It then
      returned the unresolved DataSpec whose URI is the bare video id. Once the cached prefix ran
      out, CacheDataSource opened its upstream with that id; DefaultDataSource saw a scheme-less URI
      and tried to open it as a local file (`FileNotFoundException: <videoId>` ->
      `ERROR_CODE_IO_FILE_NOT_FOUND` / 2005). The resolver now only skips resolution when the whole
      requested range is cached (`StreamCacheExt.coversRequest`, using cached content length when
      the request is open-ended), the cache's upstream resolves a bare id lazily if a cache miss
      happens mid-play, and DownloadUtil's resolver uses the same full-cache check.
- [x] **Liked-playlists NPE**: `YouTube.likedPlaylists()` forced `gridRenderer?.items!!`, throwing
      an NPE logged as "Unhandled exception" whenever YouTube's response has no playlist grid;
      now falls back to an empty list.
- [x] **Release build guard fix** (after 42): `App.kt` / `LogBuffer.kt` read `BuildConfig.VERSION_NAME`
      and `VERSION_CODE`, which `scripts/release.sh` rejects (inline compile-time constants can go
      stale in incremental builds). Added `Updater.currentVersionCode(context)` next to
      `currentVersion(context)` and switched the startup log and log export metadata to read both
      from PackageManager.
- [x] Version **0.6.1 (42)** with changelog `42.txt` (0.6.0 (35), 0.6.1 (37)/(38)/(39)/(40) were test builds;
      41 was pushed to beta). **Released as `v0.6.1`** (`7c267f99`) on 2027-01-02: `dev` and `beta` pushed,
      GitHub release published with `InnerTune-0.6.1-arm64-v8a.apk` and `InnerTune-0.6.1-armeabi-v7a.apk`,
      marked Latest.

## Next — P1
- [ ] **Lint gate** in CI (`:app:lintDebug`) once the baseline is clean.
- [ ] **Tag-driven release workflow** (build/sign/publish from GitHub Actions). Requires release
      keystore secrets; `scripts/release.sh` currently hardcodes `/workspace/tools/...`.
- [ ] **CI scope**: run on PRs + pushes to `dev`/`beta` only, add path filters, Gradle cache tuning.
- [ ] **Enable GitHub Issues** (templates already exist) or remove the issue templates.
- [ ] **Clean stale GitHub releases** (draft + old `v1.0.0` "Innertunev2(fixed)").
- [ ] **Testing**: add tests for LocalSyncUtil export naming, LibraryScanner, backup/restore;
      baseline profile + macrobenchmark for startup.
- [ ] **Code quality**: 14 `runBlocking`, 5 `GlobalScope` (App.kt), 53 `!!`; split the largest
      files (Items.kt 960, MusicService.kt 945, LocalPlaylistScreen.kt 914, DatabaseDao.kt 870,
      MainActivity.kt 818).
- [ ] **Piped fallback is dead** (`YouTube.pipedInstances` is never set) — remove or wire up.
- [ ] **Build docs**: add a short "Building" section (JDK 21, Android SDK 37.2, `./gradlew`).
