package com.neilturner.aerialviews.utils

import android.os.Looper
import android.os.Process
import timber.log.Timber

private const val WAKE_LOCK_MESSAGE = "Wake lock not active"
private const val LAUNCH_SOURCE_FRAME = "com.android.server.wm.ActivityTaskSupervisor.setLaunchSource"
private const val PAUSE_FRAME = "android.app.servertransaction.PauseActivityItem.postExecute"
private const val MAX_CAUSE_DEPTH = 10

private const val AUDIO_PORT_FRAME_CLASS_PREFIX = "android.media.AudioPortEventHandler\$"
private const val AUDIO_PORT_FRAME_METHOD = "handleMessage"
private const val AUDIO_PORT_LISTENER = "android.media.AudioManager\$OnAudioPortUpdateListener"

private const val DREAM_WINDOW_METHOD = "getWindow"
private const val DREAM_WINDOW_CLASS = "DreamService"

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

// The framework's AudioPortEventHandler delivers audio port and patch updates from its own
// HandlerThread. AudioManager clears that listener in finish() when the last AudioDeviceCallback
// unregisters, and an update that was already queued then dispatches into the null listener: an NPE
// with no app frame, thrown on a thread that no app code can catch it on. ExoPlayer registers such
// a callback for every player (AudioCapabilitiesReceiver) and drops it again in release(), so the
// race appears when the screensaver releases its video and music players. The handler is static, so
// a swallow costs audio routing updates for the rest of the process - playback itself is unaffected.
internal fun isAudioPortHandlerBug(throwable: Throwable): Boolean {
    if (throwable !is NullPointerException) return false
    if (throwable.message?.contains(AUDIO_PORT_LISTENER) != true) return false
    return throwable.stackTrace.any { frame ->
        frame.className.startsWith(AUDIO_PORT_FRAME_CLASS_PREFIX) && frame.methodName == AUDIO_PORT_FRAME_METHOD
    }
}

// Some devices (eg. the SWTV-20AE-PRO on Android 10) ship a DreamService without getWindow().
// The first call to it throws a NoSuchMethodError, which is a LinkageError, so a catch of
// Exception does not see it and it arrives here as a fatal crash. The dream cannot show anything
// without the window, but the process survives it: the system falls back to its own screensaver
// instead of the app taking the device down with it.
internal fun isDreamServiceWindowBug(throwable: Throwable): Boolean {
    if (throwable !is NoSuchMethodError) return false
    val message = throwable.message ?: return false
    return message.contains(DREAM_WINDOW_METHOD) && message.contains(DREAM_WINDOW_CLASS)
}

// The handler the guard passes a crash it does not swallow to: whatever was installed after it,
// normally Crashlytics, or the platform handler while the guard is still the outermost one.
internal fun nextHandlerFor(
    current: Thread.UncaughtExceptionHandler?,
    guard: Thread.UncaughtExceptionHandler,
    knownNext: Thread.UncaughtExceptionHandler?,
    platform: Thread.UncaughtExceptionHandler?,
): Thread.UncaughtExceptionHandler? =
    if (current === guard) {
        knownNext ?: platform
    } else {
        current ?: platform
    }

object PlatformCrashGuard {
    private enum class PlatformBug { WAKE_LOCK, AUDIO_PORT, DREAM_WINDOW }

    // The wake lock crash arrives after ActivityThread.main() has already unwound and taking the
    // looper over is a big step, so it is only swallowed a few times. The audio port crash is
    // swallowed every time with no cap: each one ends the framework's audio port handler thread, so
    // it cannot repeat in a loop, and a teardown really can produce two of them milliseconds apart
    // (the video player and then the music player both drop their audio device callback).
    private const val MAX_WAKE_LOCK_SWALLOWED = 5

    // The dream window crash happens when the dream attaches its window, which the system can ask
    // for again after the dream is detached, so it is swallowed a few times like the wake lock
    // crash rather than every time.
    private const val MAX_DREAM_WINDOW_SWALLOWED = 5

    private val handler = Thread.UncaughtExceptionHandler { thread, throwable -> onUncaught(thread, throwable) }

    // The crash this thread is already handling. Crashlytics records a crash and then hands it to
    // the handler it replaced, which can be this guard: the same throwable must not be swallowed
    // twice, or it would count twice and take the app down after a swallow.
    private val handling = ThreadLocal<Throwable?>()

    // The handler that was installed before the guard first ran. It is the platform's handler, so a
    // crash that is not swallowed still ends the process the way the platform does it: log, crash
    // dialog, kill. On a device where Crashlytics got in first it is Crashlytics instead.
    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    // What is installed below the guard, normally Crashlytics. Crashes that are not swallowed go
    // there, so real faults are still recorded as fatals.
    @Volatile
    private var nextHandler: Thread.UncaughtExceptionHandler? = null

    private var hasInstalled = false
    private var wakeLockSwallowed = 0
    private var dreamWindowSwallowed = 0

    // Describes the handler chain, for the runtime test harness and bug reports.
    internal fun chainDescription(): String {
        val outermost = Thread.getDefaultUncaughtExceptionHandler() === handler
        val next = nextHandler?.javaClass?.name ?: "none"
        val previous = previousHandler?.javaClass?.name ?: "none"
        return "outermost=$outermost next=$next previous=$previous"
    }

    /**
     * Forgets the remembered handler chain and the swallow counters, so the guard can be installed
     * from a known state.
     *
     * The guard keeps the handler it saw on its first install for the life of the process, which is
     * what it has to do in the app, but it also means that a test which installs the guard leaves
     * that state behind for the next test - and the next test then delegates its crashes to the
     * handler the earlier test happened to have installed.
     */
    internal fun resetForTests() {
        hasInstalled = false
        previousHandler = null
        nextHandler = null
        wakeLockSwallowed = 0
        dreamWindowSwallowed = 0
    }

    /**
     * Puts the guard on top of the crash handler chain, and does so again when something has been
     * installed over it.
     *
     * Crashlytics installs its own handler from a background executor shortly after the process
     * starts. Whichever handler is there at that moment becomes the one Crashlytics records a crash
     * and then hands it to, so Crashlytics ends up outermost whenever it wins that race. Calling
     * this again once the app is up - at dream start and again at dream stop - puts the guard back
     * on top with Crashlytics below it, which is what makes a swallowed crash stay a non-fatal.
     */
    fun install() {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (!hasInstalled) {
            previousHandler = current
            hasInstalled = true
        }
        val next = nextHandlerFor(current, handler, nextHandler, previousHandler)
        if (next !== nextHandler) {
            // Worth a line: it says which handler a crash that is not swallowed will go to, which is
            // how a field build shows whether Crashlytics ended up above or below the guard.
            Timber.i("PlatformCrashGuard: installed with %s below it", next?.javaClass?.name ?: "nothing")
        }
        nextHandler = next
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }

    private fun onUncaught(
        thread: Thread,
        throwable: Throwable,
    ) {
        if (handling.get() === throwable) {
            // A handler that wrapped the guard has already been offered this crash and recorded it,
            // so let the process end the way the platform would instead of swallowing it again.
            terminate(thread, throwable)
            return
        }

        handling.set(throwable)
        try {
            if (!swallow(thread, throwable)) {
                delegate(thread, throwable)
                return
            }
            // The audio port crash is thrown on a framework handler thread, which just ends.
            if (thread === Looper.getMainLooper().thread) {
                // Taking the looper over is a new dispatch, not a nested delivery of this crash.
                handling.remove()
                runMainLooper(thread)
            }
        } finally {
            handling.remove()
        }
    }

    /**
     * Takes ownership of a platform crash when the guard knows it. Returns false when the crash is
     * not one the guard swallows, or when it has already used up its budget.
     */
    private fun swallow(
        thread: Thread,
        throwable: Throwable,
    ): Boolean {
        val bug = classify(throwable) ?: return false
        if (!claimSwallow(thread, bug)) return false

        when (bug) {
            PlatformBug.AUDIO_PORT -> {
                Timber.e(throwable, "Ignoring platform audio port crash, audio routing updates stop until restart")
            }

            PlatformBug.WAKE_LOCK -> {
                Timber.e(
                    throwable,
                    "Ignoring platform wake lock crash (%d of %d)",
                    wakeLockSwallowed,
                    MAX_WAKE_LOCK_SWALLOWED,
                )
            }

            PlatformBug.DREAM_WINDOW -> {
                Timber.e(
                    throwable,
                    "Ignoring platform dream window crash (%d of %d), this device has no dream window",
                    dreamWindowSwallowed,
                    MAX_DREAM_WINDOW_SWALLOWED,
                )
            }
        }
        report(throwable)
        return true
    }

    private fun classify(throwable: Throwable): PlatformBug? =
        when {
            isAudioPortHandlerBug(throwable) -> PlatformBug.AUDIO_PORT
            isLaunchWakeLockBug(throwable) -> PlatformBug.WAKE_LOCK
            isDreamServiceWindowBug(throwable) -> PlatformBug.DREAM_WINDOW
            else -> null
        }

    /** Checks the budget for this kind of crash and records the swallow when there is room left. */
    private fun claimSwallow(
        thread: Thread,
        bug: PlatformBug,
    ): Boolean =
        when (bug) {
            PlatformBug.AUDIO_PORT -> {
                true
            }

            PlatformBug.WAKE_LOCK -> {
                if (thread !== Looper.getMainLooper().thread || wakeLockSwallowed >= MAX_WAKE_LOCK_SWALLOWED) {
                    false
                } else {
                    wakeLockSwallowed++
                    true
                }
            }

            PlatformBug.DREAM_WINDOW -> {
                if (thread !== Looper.getMainLooper().thread || dreamWindowSwallowed >= MAX_DREAM_WINDOW_SWALLOWED) {
                    false
                } else {
                    dreamWindowSwallowed++
                    true
                }
            }
        }

    // An uncaught handler must not throw: that would replace the crash that is being reported.
    private fun report(throwable: Throwable) {
        try {
            FirebaseHelper.crashlyticsException(throwable, alwaysLog = true)
        } catch (e: Exception) {
            Timber.w(e, "Unable to record the platform crash with Crashlytics")
        }
    }

    // The exception unwound ActivityThread.main(), so the main looper has to be taken over from
    // here or the thread dies with messages still queued.
    private fun runMainLooper(thread: Thread) {
        while (true) {
            try {
                Looper.loop()
            } catch (throwable: Throwable) {
                handling.set(throwable)
                try {
                    // The crash stays marked as handled while it is delegated: if Crashlytics hands
                    // the same one back, it is recognised as a duplicate and not swallowed.
                    if (!swallow(thread, throwable)) {
                        delegate(thread, throwable)
                        return
                    }
                } finally {
                    handling.remove()
                }
            }
            terminate(thread, IllegalStateException("Main looper quit"))
            return
        }
    }

    private fun delegate(
        thread: Thread,
        throwable: Throwable,
    ) {
        val next = nextHandler
        if (next != null && next !== handler) {
            next.uncaughtException(thread, throwable)
            return
        }
        terminate(thread, throwable)
    }

    // Reached only for a second delivery of a crash that is already being handled, so the handler
    // that delivered it has recorded it: end the process without letting another handler record it
    // again.
    private fun terminate(
        thread: Thread,
        throwable: Throwable,
    ) {
        val previous = previousHandler
        if (previous != null && previous !== handler) {
            previous.uncaughtException(thread, throwable)
        } else {
            Process.killProcess(Process.myPid())
        }
    }
}
