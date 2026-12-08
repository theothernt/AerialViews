package com.neilturner.aerialviews.utils

import android.os.Looper
import android.os.Process
import timber.log.Timber

private const val WAKE_LOCK_MESSAGE = "Wake lock not active"
private const val LAUNCH_SOURCE_FRAME = "com.android.server.wm.ActivityTaskSupervisor.setLaunchSource"
private const val PAUSE_FRAME = "android.app.servertransaction.PauseActivityItem.postExecute"
private const val MAX_CAUSE_DEPTH = 10

// system_server calls setWorkSource() on its "*launch*" wake lock without checking that it is held,
// and never acquires that lock when an activity pauses because the screen is turning off. When such
// a pause still resumes a next activity - what happens when the screensaver hands over to an
// activity - the platform throws out of activityPaused() and the exception arrives on our main
// thread as a fatal one. The system completes the pause itself once its 500ms pause timeout
// expires, so nothing is lost by staying alive.
internal fun isLaunchWakeLockBug(throwable: Throwable): Boolean {
    var current: Throwable? = throwable
    var depth = 0
    var hasWakeLockMessage = false

    while (current != null && depth < MAX_CAUSE_DEPTH) {
        if (current is IllegalArgumentException && current.message?.startsWith(WAKE_LOCK_MESSAGE) == true) {
            hasWakeLockMessage = true
            break
        }
        current = current.cause
        depth++
    }

    if (!hasWakeLockMessage) return false

    // The remote frames arrive as the message of a RemoteException cause rather than as its stack.
    val rendered = throwable.stackTraceToString()
    return rendered.contains(LAUNCH_SOURCE_FRAME) || rendered.contains(PAUSE_FRAME)
}

object PlatformCrashGuard {
    private const val MAX_SWALLOWED = 5

    private var swallowed = 0

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (!canSwallow(thread, throwable)) {
                delegate(previous, thread, throwable)
                return@setDefaultUncaughtExceptionHandler
            }
            swallow(throwable)
            runMainLooper(thread, previous)
        }
    }

    private fun canSwallow(
        thread: Thread,
        throwable: Throwable,
    ): Boolean =
        swallowed < MAX_SWALLOWED &&
            thread === Looper.getMainLooper().thread &&
            isLaunchWakeLockBug(throwable)

    private fun swallow(throwable: Throwable) {
        swallowed++
        Timber.e(throwable, "Ignoring platform wake lock crash ($swallowed of $MAX_SWALLOWED)")
        FirebaseHelper.crashlyticsException(throwable, alwaysLog = true)
    }

    // The exception unwound ActivityThread.main(), so the main looper has to be taken over from
    // here or the thread dies with messages still queued.
    private fun runMainLooper(
        thread: Thread,
        previous: Thread.UncaughtExceptionHandler?,
    ) {
        while (true) {
            try {
                Looper.loop()
            } catch (throwable: Throwable) {
                if (canSwallow(thread, throwable)) {
                    swallow(throwable)
                    continue
                }
                delegate(previous, thread, throwable)
                return
            }
            delegate(previous, thread, IllegalStateException("Main looper quit"))
            return
        }
    }

    private fun delegate(
        previous: Thread.UncaughtExceptionHandler?,
        thread: Thread,
        throwable: Throwable,
    ) {
        previous?.uncaughtException(thread, throwable) ?: Process.killProcess(Process.myPid())
    }
}
