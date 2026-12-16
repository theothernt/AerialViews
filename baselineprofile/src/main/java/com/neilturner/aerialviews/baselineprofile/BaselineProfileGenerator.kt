package com.neilturner.aerialviews.baselineprofile

import android.content.Intent
import android.view.KeyEvent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates baseline profiles for the screensaver's common path.
 *
 * Every flow first seeds deterministic local media and applies a test config through the
 * shell-only receiver, so it runs against local MediaStore entries with a pinned overlay engine,
 * no network providers and no update checks:
 *
 * - Startup flows (`includeInStartupProfile = true`) capture launch through first media frame:
 *   legacy and Compose overlays start with a video, while the cache-hit photo flow prewarms the
 *   Room playlist cache and starts with a photo.
 * - Playback flows contribute only to the full baseline profile: they launch into a video, wait
 *   for the first frame, skip to the next item and wait for the photo. Video-to-photo transitions,
 *   fade/skip input handling and both overlay engines are captured without inflating the startup
 *   profile.
 *
 * `TestActivity` shares `ScreenController` with the production `DreamService` entry point, making
 * it scriptable across managed and connected devices. The real dream timing can still be measured
 * with `scripts/dream_start_bench.py`.
 *
 * Run the generator against a connected device:
 * ```
 * ./gradlew :app:generateBetaReleaseBaselineProfile \
 *     -PtestConfig=true -Pandroidx.baselineprofile.forceonlyconnecteddevices=true
 * ```
 * The generated profiles are collected and merged by the baseline profile plugin.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    private val packageName: String
        get() =
            InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: throw IllegalStateException("targetAppId not passed as instrumentation runner arg")

    @Test
    fun startupLegacyOverlays() {
        val setup = prepareMixedPlayback("profile-startup-legacy-overlays", useComposeOverlays = false)
        rule.collect(packageName = packageName, includeInStartupProfile = true) {
            launchScreensaver(setup)
            setup.waitForMark("video.firstFrame")
            Thread.sleep(300)
        }
    }

    @Test
    fun startupComposeOverlays() {
        val setup = prepareMixedPlayback("profile-startup-compose-overlays", useComposeOverlays = true)
        rule.collect(packageName = packageName, includeInStartupProfile = true) {
            launchScreensaver(setup)
            setup.waitForMark("video.firstFrame")
            Thread.sleep(300)
        }
    }

    @Test
    fun startupCacheHitPhotoLegacy() {
        val setup = DreamBenchmarkFixture(packageName)
        setup.ensureMedia()
        setup.applyConfig(
            BenchmarkConfig(
                name = "profile-startup-cache-hit-photo-legacy",
                useComposeOverlays = false,
                playlistCache = true,
                mediaSelection = listOf("PHOTOS"),
            ),
        )
        setup.prewarmCache()
        rule.collect(packageName = packageName, includeInStartupProfile = true) {
            launchScreensaver(setup)
            setup.waitForMark("image.prepared")
            Thread.sleep(300)
        }
    }

    @Test
    fun playbackLegacyOverlays() {
        val setup = prepareMixedPlayback("profile-playback-legacy-overlays", useComposeOverlays = false)
        rule.collect(packageName = packageName, includeInStartupProfile = false) {
            launchAndCaptureMixedPlayback(setup)
        }
    }

    @Test
    fun playbackComposeOverlays() {
        val setup = prepareMixedPlayback("profile-playback-compose-overlays", useComposeOverlays = true)
        rule.collect(packageName = packageName, includeInStartupProfile = false) {
            launchAndCaptureMixedPlayback(setup)
        }
    }

    private fun prepareMixedPlayback(
        name: String,
        useComposeOverlays: Boolean,
    ): DreamBenchmarkFixture =
        DreamBenchmarkFixture(packageName).also { setup ->
            setup.ensureMedia()
            setup.applyConfig(
                BenchmarkConfig(
                    name = name,
                    useComposeOverlays = useComposeOverlays,
                    playlistCache = false,
                    mediaSelection = listOf("VIDEOS", "PHOTOS"),
                ),
            )
        }

    private fun MacrobenchmarkScope.launchAndCaptureMixedPlayback(setup: DreamBenchmarkFixture) {
        launchScreensaver(setup)
        setup.waitForMark("video.firstFrame")
        // Let the loading view finish its fade out, which is also what enables skipping.
        Thread.sleep(900)
        skipToNextItem(setup)
        setup.waitForMark("image.prepared")
        Thread.sleep(500)
    }

    private fun MacrobenchmarkScope.launchScreensaver(setup: DreamBenchmarkFixture) {
        pressHome()
        setup.clearLogcat()
        startActivityAndWait(screensaverIntent(packageName))
    }

    private fun MacrobenchmarkScope.skipToNextItem(setup: DreamBenchmarkFixture) {
        setup.clearLogcat()
        device.pressKeyCode(KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    private fun screensaverIntent(packageName: String): Intent =
        Intent().apply {
            setClassName(
                packageName,
                "com.neilturner.aerialviews.ui.screensaver.TestActivity",
            )
        }
}
