package com.neilturner.aerialviews.utils

import android.os.SystemClock
import android.util.Log
import androidx.tracing.Trace
import com.neilturner.aerialviews.BuildConfig

/**
 * Startup timestamps for the screensaver (dream) path, written to logcat as
 * `event;elapsedRealtimeMs[;detail]` so an adb harness can rebuild the timeline without a
 * debugger.
 *
 * [SystemClock.elapsedRealtime] is device-wide, so a benchmark running in a different process
 * can compare these values with its own timestamps. Only debug and beta flavours emit marks.
 *
 * The same marks are emitted to the platform trace: [mark] records a zero-length instant and
 * [start]/[stop] bracket an asynchronous phase named `AV:<event>`. Async sections are used
 * instead of synchronous nested sections because library tracing on the main thread can close a
 * synchronous section early; async sections end by name and cookie only when [stop] is called.
 */
object DreamTiming {
    private const val TAG = "AerialDreamTiming"
    private const val TRACE_PREFIX = "AV:"

    private val enabled =
        BuildConfig.DEBUG ||
            BuildConfig.TEST_CONFIG ||
            BuildConfig.FLAVOR.contains("beta", ignoreCase = true)

    private val activeSpans = HashMap<String, ArrayDeque<Int>>()
    private var nextCookie = 1

    fun mark(
        event: String,
        detail: String = "",
    ) {
        if (!enabled) return
        val detailSuffix = if (detail.isEmpty()) "" else ";$detail"
        Log.i(TAG, "$event;${SystemClock.elapsedRealtime()}$detailSuffix")
        // A zero-length section keeps every timeline mark visible in Perfetto traces too.
        Trace.beginSection(traceName(event))
        Trace.endSection()
    }

    /** Begins a trace-only phase that may finish on another thread or coroutine. */
    @Synchronized
    fun start(event: String) {
        if (!enabled) return
        val cookie = nextCookie++
        activeSpans.getOrPut(event) { ArrayDeque() }.addLast(cookie)
        Trace.beginAsyncSection(traceName(event), cookie)
    }

    /** Ends the latest phase begun with [start]; safe when it never started or already ended. */
    @Synchronized
    fun stop(event: String) {
        if (!enabled) return
        val stack = activeSpans[event] ?: return
        val cookie = stack.removeLastOrNull() ?: return
        if (stack.isEmpty()) activeSpans.remove(event)
        Trace.endAsyncSection(traceName(event), cookie)
    }

    private fun traceName(event: String) = TRACE_PREFIX + event
}
