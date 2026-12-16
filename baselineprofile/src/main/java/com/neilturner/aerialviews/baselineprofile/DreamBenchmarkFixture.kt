package com.neilturner.aerialviews.baselineprofile

import android.app.Instrumentation
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream

/** One deterministic screensaver scenario applied through the shell-only test config receiver. */
internal data class BenchmarkConfig(
    val name: String,
    val useComposeOverlays: Boolean,
    /** `true` exercises the normal cache-hit path; `false` forces a provider fetch on every run. */
    val playlistCache: Boolean,
    /** `PHOTOS`, `VIDEOS` or both. Seed data has plenty of copies of each. */
    val mediaSelection: List<String>,
    val clearPlaylistCache: Boolean = true,
    /** Folder under `/sdcard/Movies` used by the local provider filter. */
    val filterFolder: String = DreamBenchmarkFixture.MEDIA_FILTER_FOLDER,
)

/**
 * Seeds local media, applies test configs and waits for [DreamTiming] marks on the device.
 *
 * Everything is driven through `UiAutomation` shell commands, so the target app can be a release
 * build (`run-as` is unavailable). The media fixtures live in this test module's assets; the target
 * app only sees them after `MediaStore` has indexed the copied files.
 */
internal class DreamBenchmarkFixture(
    private val packageName: String,
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation(),
) {
    fun ensureMedia() {
        if (shell("test -f '$SEED_MARKER' && echo yes || echo no").trim() == "yes") return

        // The mixed folder has one video so a video-then-skip flow always lands on a photo next.
        // The separate video folder has enough copies for a cache-hit video playlist to stay
        // valid across a 10-iteration benchmark without wrapping to the end.
        shell(
            "rm -rf '$MEDIA_DIR' '$VIDEO_MEDIA_DIR' && " +
                "mkdir -p '$MEDIA_DIR' '$VIDEO_MEDIA_DIR'",
        )
        val photo = readAsset("bench/photo.jpg")
        val video = readAsset("bench/video.mp4")
        writeFile("$MEDIA_DIR/bench_photo_01.jpg", photo)
        writeFile("$MEDIA_DIR/bench_video_01.mp4", video)
        writeFile("$VIDEO_MEDIA_DIR/bench_video_01.mp4", video)

        val copies =
            buildString {
                for (i in 2..PHOTO_COUNT) {
                    append("cp '$MEDIA_DIR/bench_photo_01.jpg' '$MEDIA_DIR/bench_photo_%02d.jpg'; ".format(i))
                }
                for (i in 2..VIDEO_COUNT) {
                    append("cp '$VIDEO_MEDIA_DIR/bench_video_01.mp4' '$VIDEO_MEDIA_DIR/bench_video_%02d.mp4'; ".format(i))
                }
            }
        shell(copies)

        // MediaStore only exposes the files to the local provider after this scan completes.
        shell("content call --uri content://media --method scan_volume --arg external_primary")
        Thread.sleep(1_000)
        writeFile(SEED_MARKER, "seeded".toByteArray())
    }

    fun applyConfig(config: BenchmarkConfig) {
        shell("am force-stop $packageName")
        grantMediaPermissions()
        shell("logcat -c")
        // Debug builds and -PtestConfig=true builds already have the receiver enabled. On a plain
        // release build the shell can still enable the exported, shell-only receiver.
        shell("pm enable $packageName/com.neilturner.aerialviews.testconfig.TestConfigReceiver")
        val json = configJson(config)
        val output =
            shell(
                "am broadcast -n $packageName/com.neilturner.aerialviews.testconfig.TestConfigReceiver " +
                    "-a com.neilturner.aerialviews.testconfig.APPLY --es json '$json'",
            )
        if (!output.contains("Broadcast completed")) {
            throw AssertionError("Config broadcast failed: $output")
        }
        waitForLog("AerialTestConfig", "applied ${config.name}")
        Thread.sleep(200)
        shell("am force-stop $packageName")
    }

    /**
     * Runs the screensaver once unmeasured so a cache-hit benchmark has a playlist cached before
     * its first measured launch. Waiting for `playlist.resolved` is enough: the cache is written
     * before MediaService returns it.
     */
    /**
     * Installing a fresh release build does not grant the runtime media permissions the local
     * provider needs to query MediaStore. Granting them from the shell keeps the seeded media
     * visible without opening the settings UI.
     */
    private fun grantMediaPermissions() {
        val permissions =
            listOf(
                "android.permission.READ_MEDIA_IMAGES",
                "android.permission.READ_MEDIA_VIDEO",
                "android.permission.READ_MEDIA_AUDIO",
                "android.permission.READ_EXTERNAL_STORAGE",
            )
        permissions.forEach { permission ->
            shell("pm grant $packageName $permission 2>/dev/null || true")
        }
    }

    fun prewarmCache() {
        shell("am force-stop $packageName")
        shell("logcat -c")
        shell("am start -W -n $packageName/com.neilturner.aerialviews.ui.screensaver.TestActivity")
        waitForMark("playlist.resolved", 15_000)
        Thread.sleep(300)
        shell("am force-stop $packageName")
        Thread.sleep(200)
    }

    fun clearLogcat() {
        shell("logcat -c")
    }

    fun waitForMark(
        event: String,
        timeoutMs: Long = 15_000,
    ) {
        val needle = "AerialDreamTiming: $event;"
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val log = shell("logcat -d -s AerialDreamTiming:I")
            if (log.contains(needle)) return
            Thread.sleep(100)
        }
        throw AssertionError(
            "Timed out waiting for DreamTiming mark '$event' after ${timeoutMs}ms. Timing marks:\n" +
                shell("logcat -d -s AerialDreamTiming:I"),
        )
    }

    private fun waitForLog(
        tag: String,
        needle: String,
        timeoutMs: Long = 10_000,
    ) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val log = shell("logcat -d -s $tag:I")
            if (log.contains(needle)) return
            Thread.sleep(100)
        }
        throw AssertionError(
            "Timed out waiting for log '$needle' from $tag. Recent logcat:\n" +
                shell("logcat -d -s $tag:I"),
        )
    }

    private fun readAsset(path: String): ByteArray =
        instrumentation.context.assets.open(path).use { input ->
            ByteArrayOutputStream().also { input.copyTo(it) }.toByteArray()
        }

    /**
     * Writes a file through the shell's stdin-less command interface in base64 chunks. Each chunk
     * is a multiple of four characters, so the concatenation decodes to the original bytes.
     */
    private fun writeFile(
        remotePath: String,
        bytes: ByteArray,
    ) {
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        var first = true
        for (chunk in encoded.chunked(CHUNK_SIZE)) {
            val redirect = if (first) ">" else ">>"
            shell("echo -n '$chunk' | base64 -d $redirect '$remotePath'")
            first = false
        }
        val size = shell("wc -c < '$remotePath'").trim().toLongOrNull()
        if (size != bytes.size.toLong()) {
            throw AssertionError("Seeding $remotePath failed: expected ${bytes.size} bytes, device has $size")
        }
    }

    /**
     * Runs [script] through `/system/bin/sh` over the shell command's stdin pipe.
     *
     * `UiAutomation.executeShellCommand` does not reliably interpret shell operators or quoting,
     * which both the base64 file seeding and `&&`/loops need. Feeding the script to `sh` as stdin
     * gives full shell syntax and still runs with shell identity.
     */
    private fun shell(script: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fds = instrumentation.uiAutomation.executeShellCommandRw("/system/bin/sh")
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(fds[1]).use { out ->
                    out.write(script.toByteArray(Charsets.UTF_8))
                    out.write('\n'.code)
                    out.flush()
                }
                return ParcelFileDescriptor.AutoCloseInputStream(fds[0]).use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                }
            } catch (ex: Exception) {
                fds.forEach {
                    try {
                        it.close()
                    } catch (_: Exception) {
                        // Best effort cleanup of the other half of the pipe.
                    }
                }
                throw ex
            }
        }
        val quoted = script.replace("'", "'\\''")
        val pfd = instrumentation.uiAutomation.executeShellCommand("/system/bin/sh -c '$quoted'")
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
    }

    private fun configJson(config: BenchmarkConfig): String {
        val selections = config.mediaSelection.joinToString(",") { "\"$it\"" }
        val engine = if (config.useComposeOverlays) "COMPOSE" else "LEGACY"
        return """
            {
              "name": "${config.name}",
              "general": {
                "playlistCache": ${config.playlistCache},
                "useComposeScreensaver": ${config.useComposeOverlays},
                "screensaverEngine": "$engine",
                "startScreensaverOnLaunch": false,
                "shuffleVideos": false,
                "removeDuplicates": false,
                "autoTimeOfDay": false,
                "wifiOnly": false,
                "slideshowSpeed": "10",
                "clearPlaylistCache": ${config.clearPlaylistCache},
                "buttonRightPress": "SKIP_NEXT"
              },
              "providers": {
                "local": {
                  "enabled": true,
                  "searchType": "MEDIA_STORE",
                  "mediaSelection": [$selections],
                  "filterEnabled": true,
                  "filterFolder": "${config.filterFolder}"
                }
              }
            }
        """.trimIndent().replace("\n", "")
    }

    companion object {
        const val MEDIA_DIR = "/sdcard/Movies/AerialViewsBench"
        const val VIDEO_MEDIA_DIR = "/sdcard/Movies/AerialViewsBenchVideo"
        const val MEDIA_FILTER_FOLDER = "/Movies/AerialViewsBench"
        const val VIDEO_FILTER_FOLDER = "/Movies/AerialViewsBenchVideo"
        const val PHOTO_COUNT = 39
        const val VIDEO_COUNT = 12

        private const val SEED_MARKER = "$MEDIA_DIR/.seeded-v2"
        private const val CHUNK_SIZE = 16_384
    }
}
