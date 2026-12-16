package com.neilturner.aerialviews.baselineprofile

import android.content.Intent
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.Metric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.benchmark.traceprocessor.TraceProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Startup benchmarks for the screensaver's common path.
 *
 * Every test seeds deterministic local media and applies a test config that pins the overlay
 * engine and disables every remote provider. [StartupTimingMetric] reports time to initial
 * display; the trace metrics come from the `AV:*` phases emitted by `DreamTiming`:
 *
 * - `launchToMediaSumMs`: activity attach through first media frame (image prepared or video first
 *   frame)
 * - `screenBuildSumMs`: `ScreenController` construction and overlay/layout setup
 * - `playlistResolveSumMs`: playlist cache read or local provider fetch
 * - `firstMediaSumMs`: starting playback through first media frame
 * Each section also reports a `*Count` metric, which should be 1 for every iteration; a zero count
 * means tracing missed that phase in an iteration.
 *
 * The cache-hit tests prewarm the Room playlist cache, so only the cache read and media startup
 * are measured. The cache-miss test disables the cache so the provider fetch is included. WARM
 * tests reuse a running app process, which is the typical repeat-screensaver path on TV.
 *
 * Run against a connected device, for example a single test:
 * ```
 * ./gradlew :baselineprofile:connectedBetaBenchmarkReleaseAndroidTest \
 *     -PtestConfig=true \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.neilturner.aerialviews.baselineprofile.StartupBenchmarks#coldStartupCacheHitPhotoLegacyWithProfile
 * ```
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class StartupBenchmarks {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val packageName: String
        get() =
            InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: throw IllegalStateException("targetAppId not passed as instrumentation runner arg")

    @Test
    fun coldStartupCacheHitPhotoLegacyWithProfile() =
        benchmarkStartup(
            name = "bench-cold-cache-hit-photo-legacy",
            useComposeOverlays = false,
            playlistCache = true,
            mediaSelection = listOf("PHOTOS"),
            startupMode = StartupMode.COLD,
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        )

    @Test
    fun coldStartupCacheHitPhotoLegacyNoProfile() =
        benchmarkStartup(
            name = "bench-cold-cache-hit-photo-legacy-no-profile",
            useComposeOverlays = false,
            playlistCache = true,
            mediaSelection = listOf("PHOTOS"),
            startupMode = StartupMode.COLD,
            compilationMode = CompilationMode.None(),
        )

    @Test
    fun coldStartupCacheHitPhotoCompose() =
        benchmarkStartup(
            name = "bench-cold-cache-hit-photo-compose",
            useComposeOverlays = true,
            playlistCache = true,
            mediaSelection = listOf("PHOTOS"),
            startupMode = StartupMode.COLD,
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        )

    @Test
    fun coldStartupCacheHitVideoLegacy() =
        benchmarkStartup(
            name = "bench-cold-cache-hit-video-legacy",
            useComposeOverlays = false,
            playlistCache = true,
            mediaSelection = listOf("VIDEOS"),
            startupMode = StartupMode.COLD,
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
            filterFolder = DreamBenchmarkFixture.VIDEO_FILTER_FOLDER,
        )

    @Test
    fun coldStartupCacheMissPhotoLegacy() =
        benchmarkStartup(
            name = "bench-cold-cache-miss-photo-legacy",
            useComposeOverlays = false,
            playlistCache = false,
            mediaSelection = listOf("PHOTOS"),
            startupMode = StartupMode.COLD,
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        )

    @Test
    fun warmStartupCacheHitPhotoLegacy() =
        benchmarkStartup(
            name = "bench-warm-cache-hit-photo-legacy",
            useComposeOverlays = false,
            playlistCache = true,
            mediaSelection = listOf("PHOTOS"),
            startupMode = StartupMode.WARM,
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        )

    @Test
    fun warmStartupCacheHitPhotoCompose() =
        benchmarkStartup(
            name = "bench-warm-cache-hit-photo-compose",
            useComposeOverlays = true,
            playlistCache = true,
            mediaSelection = listOf("PHOTOS"),
            startupMode = StartupMode.WARM,
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        )

    private fun benchmarkStartup(
        name: String,
        useComposeOverlays: Boolean,
        playlistCache: Boolean,
        mediaSelection: List<String>,
        startupMode: StartupMode,
        compilationMode: CompilationMode,
        filterFolder: String = DreamBenchmarkFixture.MEDIA_FILTER_FOLDER,
    ) {
        val setup = DreamBenchmarkFixture(packageName)
        setup.ensureMedia()
        setup.applyConfig(
            BenchmarkConfig(
                name = name,
                useComposeOverlays = useComposeOverlays,
                playlistCache = playlistCache,
                mediaSelection = mediaSelection,
                clearPlaylistCache = true,
                filterFolder = filterFolder,
            ),
        )
        if (playlistCache) {
            setup.prewarmCache()
        }

        rule.measureRepeated(
            packageName = packageName,
            metrics = metrics(),
            compilationMode = compilationMode,
            startupMode = startupMode,
            iterations = ITERATIONS,
            setupBlock = {
                pressHome()
            },
            measureBlock = {
                startActivityAndWait(screensaverIntent(packageName))
                // The async media load closes the AV:first_media/AV:launch sections after the
                // activity's first frame. Keep capture open long enough for that to finish.
                Thread.sleep(MEDIA_SETTLE_MS)
            },
        )
    }

    @OptIn(ExperimentalMetricApi::class)
    private fun metrics(): List<Metric> =
        listOf(
            StartupTimingMetric(),
            DreamPhaseMetric("AV:launch", "launchToMedia"),
            DreamPhaseMetric("AV:screen_build", "screenBuild"),
            DreamPhaseMetric("AV:playlist_resolve", "playlistResolve"),
            DreamPhaseMetric("AV:first_media", "firstMedia"),
        )

    private fun screensaverIntent(packageName: String): Intent =
        Intent().apply {
            setClassName(
                packageName,
                "com.neilturner.aerialviews.ui.screensaver.TestActivity",
            )
        }

    private companion object {
        const val ITERATIONS = 5
        const val MEDIA_SETTLE_MS = 2_500L
    }
}

/**
 * Reads one `AV:*` async slice by its slice name.
 *
 * `TraceSectionMetric`'s built-in process-track query matches the track name, not the slice name,
 * and drops iterations whose section is absent. This query selects `slice.name` directly from both
 * thread and process tracks and always reports a 0 ms / 0 count measurement for a missing phase,
 * so every iteration is represented in the merged result.
 */
@OptIn(ExperimentalMetricApi::class)
private class DreamPhaseMetric(
    private val sectionName: String,
    private val label: String,
) : TraceMetric() {
    override fun getMeasurements(
        captureInfo: Metric.CaptureInfo,
        traceSession: TraceProcessor.Session,
    ): List<Metric.Measurement> {
        val packageName = captureInfo.targetPackageName.replace("'", "''")
        val name = sectionName.replace("'", "''")
        val query =
            """
            SELECT s.name AS name, s.ts AS ts, s.dur AS dur
            FROM slice s
            INNER JOIN thread_track tt ON s.track_id = tt.id
            INNER JOIN thread t ON tt.utid = t.utid
            INNER JOIN process p ON t.upid = p.upid
            WHERE p.name LIKE '$packageName%' AND s.name = '$name' AND s.dur >= 0
            UNION ALL
            SELECT s.name AS name, s.ts AS ts, s.dur AS dur
            FROM slice s
            INNER JOIN process_track pt ON s.track_id = pt.id
            INNER JOIN process p ON pt.upid = p.upid
            WHERE p.name LIKE '$packageName%' AND s.name = '$name' AND s.dur >= 0
            ORDER BY ts
            """.trimIndent()
        val rows = traceSession.query(query).toList()
        val totalMs = rows.sumOf { it.long("dur") } / 1_000_000.0
        return listOf(
            Metric.Measurement("${label}SumMs", totalMs),
            Metric.Measurement("${label}Count", rows.size.toDouble()),
        )
    }
}
