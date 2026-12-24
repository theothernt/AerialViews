# Runtime provider testing

Test configuration for driving the app against real servers at runtime. This is aimed at
verifying **release** builds (R8 code/resource shrinking is enabled for `release` build types),
where reflection breakage only shows up.

## Model: one config file per provider

Each file in [`configs/`](configs) enables exactly **one** provider. Before applying a file the
applier disables every provider, including the built in community feeds, so a test run only ever
talks to the server under test and results cannot be polluted by a previously enabled provider.

The loop is:

1. push a config
2. relaunch the app
3. confirm image playback works
4. confirm video playback works
5. move to the next config

`general` holds the `GeneralPrefs` overrides that make the run deterministic (no playlist cache,
no shuffle, screensaver starts on launch, no time-of-day filtering).

## File format

```json
{
  "name": "samba",
  "description": "Human readable note about what this config points at",
  "general": {
    "playlistCache": false,
    "startScreensaverOnLaunch": true,
    "shuffleVideos": false,
    "autoTimeOfDay": false,
    "wifiOnly": false
  },
  "providers": {
    "samba": {
      "enabled": true,
      "hostName": "192.0.2.50"
    }
  }
}
```

Top level keys:

| Key | Required | Meaning |
|---|---|---|
| `name` | no | Identifier for the config, used in logs |
| `description` | no | Free text note, ignored by the app |
| `general` | no | `GeneralPrefs` overrides, see below |
| `providers` | yes | Provider blocks, see below |

### `general` keys

| Key | Pref | Notes |
|---|---|---|
| `playlistCache` | `GeneralPrefs.playlistCache` | Keep `false` so every run re-fetches from the server |
| `startScreensaverOnLaunch` | `GeneralPrefs.startScreensaverOnLaunch` | `true` starts playback on launch, no UI interaction needed. The applier maps the OK button to `EXIT_TO_SETTINGS` if no button is mapped already |
| `shuffleVideos` | `GeneralPrefs.shuffleVideos` | `false` keeps ordering stable between runs |
| `autoTimeOfDay` | `GeneralPrefs.autoTimeOfDay` | `false` stops the time of day filter hiding content |
| `wifiOnly` | `GeneralPrefs.wifiOnly` | `false` allows the emulator/host network |
| `slideshowSpeed` | `GeneralPrefs.slideshowSpeed` | Seconds each photo is shown, as the string value from the settings list (e.g. `"3"`, `"30"`) |
| `messageApiEnabled` | `GeneralPrefs.messageApiEnabled` | Optional, exposes the Ktor message API on port 8081 |
| `messageApiPort` | `GeneralPrefs.messageApiPort` | Optional, defaults to `8081` |
| `useComposeScreensaver` | `GeneralPrefs.useComposeScreensaver` | Optional opt-in setting for the Compose overlays |
| `screensaverEngine` | `GeneralPrefs.screensaverEngineOverride` | `AUTO`, `COMPOSE` or `LEGACY`. Pins the overlay engine; `LEGACY` bypasses the 10% Compose roll-out so a benchmark is deterministic |
| `removeDuplicates` | `GeneralPrefs.removeDuplicates` | Optional duplicate-by-filename filter toggle |
| `clearPlaylistCache` | clears the Room playlist cache | Optional, applied before the rest of the config |
| `buttonRightPress` | `GeneralPrefs.buttonRightPress` | Optional D-pad right mapping, for example `SKIP_NEXT` |
| `slideshowSpeed` | `GeneralPrefs.slideshowSpeed` | Seconds per item, so a run does not wait the default 30s between photos |
| `photoScalePortrait` | `GeneralPrefs.photoScalePortrait` | `CENTER_CROP` or `FIT_CENTER`, the same values as the photo scaling settings |
| `photoScaleLandscape` | `GeneralPrefs.photoScaleLandscape` | `CENTER_CROP` or `FIT_CENTER`, the same values as the photo scaling settings |

`MainActivity` deliberately only auto-starts the screensaver when a button is mapped to
`EXIT_TO_SETTINGS`, so a user can always get back to settings. When `startScreensaverOnLaunch`
is `true` and no such mapping exists, the applier maps OK press (`button_ok_press`) to
`EXIT_TO_SETTINGS` for the test run. It does not overwrite an existing mapping.

### `overlay` block

Overlay metadata is normally set in the settings screens. The optional `overlay` block sets one
metadata slot from a config, so an overlay change can be tested without touching the device.

| Key | Pref |
|---|---|
| `metadataSlot` | Which metadata overlay slot to change, `1` to `4` (default `1`) |
| `videoFields` | `GeneralPrefs.overlayMetadata<N>Videos`, comma separated, for example `DESC` or `POI,LOCATION` |
| `photoFields` | `GeneralPrefs.overlayMetadata<N>Photos`, comma separated, for example `DESCRIPTION,LOCATION,DATE_TAKEN` |
| `combinePhotoFields` | `GeneralPrefs.overlayMetadata<N>PhotosCombine`, shows every photo field that has a value joined by `·` instead of only the first one |
| `slot` | Slot to assign, for example `SLOT_TOP_LEFT2`. Use with `slotOverlay` |
| `slotOverlay` | Overlay type for `slot`, for example `MESSAGE1` or `EMPTY` |

The video field names are `POI`, `DESC`, `TITLE`, `LOCATION`, `DATE_TAKEN`, `DESCRIPTION`,
`ALBUM_NAME`, `FILENAME`, `FOLDER_FILENAME` and `FOLDER_ONLY`. The photo field names are
`LOCATION`, `DATE_TAKEN`, `DESCRIPTION`, `ALBUM_NAME`, `FILENAME`, `FOLDER_FILENAME` and
`FOLDER_ONLY`. Metadata #1 is shown by default, so a `metadataSlot` of `1` needs no other overlay
setup. `combinePhotoFields` only affects photos; video overlays keep the first field behaviour.

Immich serves thumbnails from a URL that ends in `thumbnail`, so `FILENAME` shows that word rather
than the asset name. Pick other fields in an Immich config.

### Provider blocks

`providers` accepts these keys. Any provider not present in the file is disabled before the
file is applied.

The `samba2` and `webdav2` blocks are the second account slots and take the same fields as
`samba` and `webdav`. Blank fields fall back to the first slot.

#### `local`

Local MediaStore or folder-access media. Used by the baseline profile generator and startup
benchmarks with fixture files seeded on the device.

| Key | Pref |
|---|---|
| `enabled` | `LocalMediaPrefs.enabled` |
| `searchType` | `LocalMediaPrefs.searchType` (`MEDIA_STORE`, `FOLDER_ACCESS`) |
| `mediaSelection` | `LocalMediaPrefs.mediaSelection` (`VIDEOS`, `PHOTOS`, `MUSIC`) |
| `filterEnabled` | `LocalMediaPrefs.filterEnabled` |
| `filterFolder` | `LocalMediaPrefs.filterFolder`, for example `/Movies/AerialViewsBench` |
| `excludeFilenameTerms` | `LocalMediaPrefs.excludeFilenameTerms` |
| `legacyVolume` | `LocalMediaPrefs.legacyVolume`, for `FOLDER_ACCESS` |
| `legacyFolder` | `LocalMediaPrefs.legacyFolder`, for `FOLDER_ACCESS` |
| `legacySearchSubfolders` | `LocalMediaPrefs.legacySearchSubfolders` |

#### `customFeed`

| Key | Pref |
|---|---|
| `enabled` | `CustomFeedPrefs.enabled` |
| `urls` | `CustomFeedPrefs.urls` (comma separated) |
| `quality` | `CustomFeedPrefs.quality` (`VIDEO_1080_H264`, `VIDEO_1080_SDR`, `VIDEO_1080_HDR`, `VIDEO_4K_SDR`, `VIDEO_4K_HDR`) |

The URL is a base path containing `manifest.json`, which points at `entries.json`.

Applying a custom feed config runs the same validation the settings screen does, so the feed is
fetched and its resolved URLs cached before the app relaunches. Applying is therefore
asynchronous: give the broadcast a second or two before force-stopping the app.

#### `samba`

| Key | Pref |
|---|---|
| `enabled` | `SambaMediaPrefs.enabled` |
| `hostName` | `SambaMediaPrefs.hostName` |
| `domainName` | `SambaMediaPrefs.domainName` |
| `shareName` | `SambaMediaPrefs.shareName`, accepts `share/path/inside/share` |
| `userName` | `SambaMediaPrefs.userName` |
| `password` | `SambaMediaPrefs.password` |
| `searchSubfolders` | `SambaMediaPrefs.searchSubfolders` |
| `enableEncryption` | `SambaMediaPrefs.enableEncryption` |
| `mediaSelection` | `SambaMediaPrefs.mediaSelection` (`VIDEOS`, `PHOTOS`, `MUSIC`) |

#### `webdav`

| Key | Pref |
|---|---|
| `enabled` | `WebDavMediaPrefs.enabled` |
| `scheme` | `WebDavMediaPrefs.scheme` (`HTTP`, `HTTPS`) |
| `hostName` | `WebDavMediaPrefs.hostName` |
| `pathName` | `WebDavMediaPrefs.pathName` |
| `userName` | `WebDavMediaPrefs.userName` |
| `password` | `WebDavMediaPrefs.password` |
| `searchSubfolders` | `WebDavMediaPrefs.searchSubfolders` |
| `validateSsl` | `WebDavMediaPrefs.validateSsl` |
| `mediaSelection` | `WebDavMediaPrefs.mediaSelection` |

This provider is also the way to exercise a CalDAV/Nextcloud style endpoint, since those are
WebDAV servers. There is no separate CalDAV provider in the app.

#### `immich`

| Key | Pref |
|---|---|
| `enabled` | `ImmichMediaPrefs.enabled` |
| `url` | `ImmichMediaPrefs.url` (server root) |
| `pathName` | `ImmichMediaPrefs.pathName` (shared link path, for `SHARED_LINK`) |
| `apiKey` | `ImmichMediaPrefs.apiKey` |
| `authType` | `ImmichMediaPrefs.authType` (`SHARED_LINK`, `API_KEY`) |
| `validateSsl` | `ImmichMediaPrefs.validateSsl` |
| `imageType` | `ImmichMediaPrefs.imageType` (`PREVIEW`, `FULLSIZE`, `ORIGINAL`) |
| `videoType` | `ImmichMediaPrefs.videoType` (`TRANSCODED`, `ORIGINAL`) |
| `mediaSelection` | `ImmichMediaPrefs.mediaSelection` |
| `albumIds` | `ImmichMediaPrefs.selectedAlbumIds` (album IDs from the server's album list) |
| `includeFavorites` | `ImmichMediaPrefs.includeFavorites` (`DISABLED`, `100`, `200`, `300`, `400`) |
| `includeRandom` | `ImmichMediaPrefs.includeRandom` (`DISABLED`, `100`, `200`, `300`, `400`) |
| `includeRecent` | `ImmichMediaPrefs.includeRecent` (`DISABLED`, `100`, `200`, `300`, `400`) |
| `includeRatings` | `ImmichMediaPrefs.includeRatings` (star ratings `1`-`5`) |

Albums are normally selected in the UI from the server's own album list, but `albumIds` lets a
config name them directly — the IDs come from the server's `GET /api/albums` response — so a single
fixture album can be tested without touching the device UI. An empty list clears any previous
selection. A run therefore needs at least one of `albumIds`, `includeFavorites`, `includeRandom`,
`includeRecent` or `includeRatings`; without one the provider has nothing to fetch and returns
"No files found" without logging anything.

#### `ncMemories`

| Key | Pref |
|---|---|
| `enabled` | `NCMemoriesMediaPrefs.enabled` |
| `url` | `NCMemoriesMediaPrefs.url` |
| `username` | `NCMemoriesMediaPrefs.username` |
| `password` | `NCMemoriesMediaPrefs.password` |
| `validateSsl` | `NCMemoriesMediaPrefs.validateSsl` |
| `favoritesName` | `NCMemoriesMediaPrefs.favoritesName` |
| `recentName` | `NCMemoriesMediaPrefs.recentName` |
| `mediaSelection` | `NCMemoriesMediaPrefs.mediaSelection` |
| `includeFavorites` | `NCMemoriesMediaPrefs.includeFavorites` (`DISABLED`, `100`, `200`, `300`, `400`) |
| `includeRecent` | `NCMemoriesMediaPrefs.includeRecent` (`DISABLED`, `100`, `200`, `300`, `400`) |

`favoritesName` and `recentName` only name the Memories albums to treat as favourites and recent.
The `includeFavorites`/`includeRecent` counts are what actually fetch them, and albums are picked in
the UI from the server's own list, so a config needs at least one non-`DISABLED` count; otherwise
the provider has nothing to fetch and returns "No files found" without logging anything.

## Real credentials

The sample configs in [`configs/`](configs) contain placeholder values only. Keep the filled in
copies out of git:

```sh
mkdir -p local/test-configs
cp docs/testing/configs/samba.json local/test-configs/samba.json
# edit local/test-configs/samba.json with the real host/credentials
```

`local/test-configs/` is gitignored.

Applying a config is asynchronous — the broadcast returns before the preferences have been
written, and a custom feed needs its URL fetched and validated during that time. Wait a couple of
seconds (or poll the log for `TestConfigApplier: applied config`) before force-stopping the app.

## Applying a config

The applier lives in `app/src/main/java/com/neilturner/aerialviews/testconfig/` and is registered
in the manifest as a receiver. It is **disabled unless the build opts in** with
`-PtestConfig=true`, so it is absent from distributed builds. The receiver also only accepts
requests from the shell. On a successful apply it logs `AerialTestConfig: applied <name>`, which
lets instrumentation harnesses wait for the asynchronous write to finish.

Before applying a config the applier disables **every** provider, including the built in
community feeds (Comm1, Comm2, Amazon, Apple). Those are enabled by default and would otherwise
contribute hundreds of items and dominate the playlist, so a test run would take a long time to
reach the provider under test. A config file therefore only needs to name the provider it tests.

```sh
# 1. Build and install the build under test (R8 enabled for release builds)
./gradlew :app:assembleBetaRelease -PtestConfig=true
adb install -r app/build/outputs/apk/beta/release/app-beta-release.apk

# 2. Copy the config into the app's own files dir
#    (adb push into /sdcard/Android/data is blocked by scoped storage)
adb shell "run-as com.neilturner.aerialviews sh -c 'cat > files/test-config.json'" < local/test-configs/samba.json

# 3. Apply it
adb shell am broadcast \
  -n com.neilturner.aerialviews/com.neilturner.aerialviews.testconfig.TestConfigReceiver \
  -a com.neilturner.aerialviews.testconfig.APPLY \
  --es path /data/data/com.neilturner.aerialviews/files/test-config.json

# 4. Relaunch so the app picks up the new settings
adb shell am force-stop com.neilturner.aerialviews
adb shell am start -n com.neilturner.aerialviews/com.neilturner.aerialviews.ui.MainActivity
```

`run-as` only works on debuggable builds. For a release build, pass the config inline instead. The
quotes have to survive the trip through the device shell, so they are single quoted there:

```sh
adb shell "am broadcast \
  -n com.neilturner.aerialviews/com.neilturner.aerialviews.testconfig.TestConfigReceiver \
  -a com.neilturner.aerialviews.testconfig.APPLY \
  --es json '$(cat local/test-configs/samba.json)'"
```

The app id differs for debug builds, where it is `com.neilturner.aerialviews.debug`.

## Injecting platform crashes

The receiver can also throw a fake framework crash on a worker thread, to check on a real device
that `PlatformCrashGuard` swallows it (recorded as a non-fatal, process stays alive) instead of it
reaching Crashlytics as a fatal. Pass it as the `crash` extra instead of a config:

| Value | Crash |
|---|---|
| `audioPort` | Audio port handler NPE from `AudioPortEventHandler` |
| `mediaCodecDisplay` | `MediaCodec$1.onDisplayChanged` NPE on `DisplayInfo.getMode()` (Shield vendor firmware) |
| `gmsCertificates` | `GoogleCertificatesRslt: not allowed` SecurityException from GMS Measurement (capped at 5 swallows) |

```sh
adb shell am broadcast \
  -n com.neilturner.aerialviews/com.neilturner.aerialviews.testconfig.TestConfigReceiver \
  -a com.neilturner.aerialviews.testconfig.APPLY \
  --es crash mediaCodecDisplay
```

The receiver reinstalls `PlatformCrashGuard` on top first, exactly as dream start does, then logs
the handler chain (`crash chain outermost=...`) and `throwing the mediaCodecDisplay crash`. A PASS
is the app still running afterwards with an `Ignoring platform ... crash` log line and no fatal in
Crashlytics.

## Verifying a run

```sh
# Provider/fetch level logging
adb logcat -s MediaService:* SambaMediaProvider:* WebDavMediaProvider:* ImmichMediaProvider:* NCMemoriesMediaProvider:* CustomFeedProvider:*

# R8 breakage signatures
adb logcat | grep -E "ClassNotFoundException|NoSuchMethodException|NoSuchFieldError|NoSuchMethodError"
```

For image/video playback, use the Android CLI to capture the screen while the playlist runs:

```sh
android screen capture --output /tmp/aerial-check.png
```

The playlist is built from both photos and videos, so leave `mediaSelection` as
`["VIDEOS", "PHOTOS"]` and confirm the two media types both appear in the log output.

## The per provider loop

```sh
for config in local/test-configs/*.json; do
  adb shell "run-as com.neilturner.aerialviews sh -c 'cat > files/test-config.json'" < "$config"
  adb shell am broadcast \
    -n com.neilturner.aerialviews/com.neilturner.aerialviews.testconfig.TestConfigReceiver \
    -a com.neilturner.aerialviews.testconfig.APPLY \
    --es path /data/data/com.neilturner.aerialviews/files/test-config.json
  adb shell am force-stop com.neilturner.aerialviews
  adb shell am start -n com.neilturner.aerialviews/com.neilturner.aerialviews.ui.MainActivity
  # ... check image playback, then video playback, then move to the next config
done
```

If `startScreensaverOnLaunch` is enabled, `MainActivity` starts the screensaver automatically
because the applier provides the required `EXIT_TO_SETTINGS` button mapping. To skip the main
menu entirely for a one-off launch, start the screensaver directly:

```sh
adb shell am start -n com.neilturner.aerialviews/com.neilturner.aerialviews.ui.screensaver.TestActivity
```

## Baseline profiles and startup benchmarks

The `:baselineprofile` module drives these flows through `DreamBenchmarkFixture`:

- seeds deterministic local media from `baselineprofile/src/main/assets/bench` into
  `/sdcard/Movies/AerialViewsBench` (photos plus one video) and
  `/sdcard/Movies/AerialViewsBenchVideo` (videos only for the video benchmark)
- grants the app's runtime media permissions and applies a `TestConfig` with the local provider
  enabled, remote providers disabled and `screensaverEngine` pinned to `LEGACY` or `COMPOSE`
- waits on `DreamTiming` marks (`video.firstFrame`, `image.prepared`, `media.visible`) rather than
  fixed sleeps

The generator has three startup flows (legacy and Compose overlays through the first video frame,
plus a cache-hit photo flow) and two playback-only flows (legacy and Compose overlays: first
video frame, skip, then photo) so the startup profile stays limited to launch. The startup benchmarks
compare cold/warm, cache-hit/cache-miss, photo/video and legacy/Compose overlay scenarios. They
report `StartupTimingMetric` plus a custom trace metric over `DreamTiming`'s `AV:*` trace sections
(`launchToMediaSumMs`, `screenBuildSumMs`, `playlistResolveSumMs`, `firstMediaSumMs`, plus a
`*Count` per section that should be 1 every iteration). Missing sections report zero instead of
dropping the iteration.

Run generation on a connected device (the project also defines a managed TV emulator, hence
`forceonlyconnecteddevices`):

```sh
./gradlew :app:generateBetaReleaseBaselineProfile \
  -PtestConfig=true \
  -Pandroidx.baselineprofile.forceonlyconnecteddevices=true
```

This writes `app/src/betaRelease/generated/baselineProfiles/baseline-prof.txt` and
`startup-prof.txt`. If a differently signed build of the app is already installed, uninstall it
first; the test runner cannot replace a package with a different signature.

Run one benchmark, for example the cold cache-hit legacy-overlay case, against a connected device
(the benchmark variant needs a profile in the APK, so generate one first):

```sh
./gradlew :baselineprofile:connectedBetaBenchmarkReleaseAndroidTest \
  -PtestConfig=true \
  -Pandroid.testInstrumentationRunnerArguments.class=com.neilturner.aerialviews.baselineprofile.StartupBenchmarks#coldStartupCacheHitPhotoLegacyWithProfile
```

The fixture files stay on the device between runs (a `.seeded-v2` marker skips reseeding); delete
`/sdcard/Movies/AerialViewsBench*` and rescan MediaStore to reset them. `DreamTiming` marks are
also logged to logcat as `AerialDreamTiming: event;elapsedRealtimeMs` and remain compatible with
`scripts/dream_start_bench.py`.
