package com.neilturner.aerialviews.utils

import android.os.Looper
import android.os.Process
import timber.log.Timber

private const val WAKE_LOCK_MESSAGE = "Wake lock not active"
private const val LAUNCH_SOURCE_FRAME = "com.android.server.wm.ActivityTaskSupervisor.setLaunchSource"
private const val PAUSE_FRAME = "android.app.servertransaction.PauseActivityItem.postExecute"
private const val MAX_CAUSE_DEPTH = 10

private const val AUDIO_PORT_FRAME_CLASS_PREFIX = $$"android.media.AudioPortEventHandler$"
private const val AUDIO_PORT_FRAME_METHOD = "handleMessage"
private const val AUDIO_PORT_LISTENER = $$"android.media.AudioManager$OnAudioPortUpdateListener"

private const val GMS_UNSAFE_INTENT_METHOD = "permitUnsafeIntentLaunch"
private const val GMS_UNSAFE_INTENT_CLASS = $$"StrictMode$VmPolicy$Builder"
private const val GMS_FRAME_CLASS_PREFIX = "com.google.android.gms."

private const val MEDIA_CODEC_DISPLAY_FRAME_CLASS_PREFIX = $$"android.media.MediaCodec$"
private const val MEDIA_CODEC_DISPLAY_FRAME_METHOD = "onDisplayChanged"
private const val DISPLAY_INFO_GET_MODE = "DisplayInfo.getMode()"

private const val GOOGLE_CERTIFICATES_RESULT = "GoogleCertificatesRslt"
private const val GOOGLE_CERTIFICATES_NOT_ALLOWED = "not allowed"
private const val GOOGLE_CERTIFICATES_PKG = "pkg=com.neilturner.aerialviews"
private const val GMS_MEASUREMENT_FRAME_CLASS_PREFIX = "com.google.android.gms.internal.measurement."

private const val TOKEN_MUST_NOT_BE_NULL = "token must not be null"
private const val INPUT_METHOD_MANAGER_CLASS = "android.view.inputmethod.InputMethodManager"
private const val INPUT_METHOD_MANAGER_PROXY_CLASS_PREFIX =
    $$"com.android.internal.view.IInputMethodManager$"
private const val HANDLE_INPUT_SOURCE_CHANGE_METHOD = "handleInputSourceChange"
private const val CALLED_WITH_VALID_TOKEN_FRAME = "calledWithValidTokenLocked"
private const val BEYONDER_IME_FRAME = "switchToBeyonderIme"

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

// Play Services calls StrictMode.VmPolicy.Builder.permitUnsafeIntentLaunch() while connecting to
// GMS, behind a PlatformVersion.isAtLeastS() check. That method has been public API since Android
// 12 (API 31), so a device that reports API 31+ but whose framework.jar lacks it is running a
// modified or incomplete framework - typically a ported ROM that spoofs its version. The failure
// is a NoSuchMethodError on a GMS handler thread, which would otherwise take the whole process
// down. GMS is degraded for the rest of the session, but the app and screensaver stay alive.
internal fun isGmsUnsafeIntentBug(throwable: Throwable): Boolean {
    if (throwable !is NoSuchMethodError) return false
    val message = throwable.message ?: return false
    if (!message.contains(GMS_UNSAFE_INTENT_METHOD) || !message.contains(GMS_UNSAFE_INTENT_CLASS)) {
        return false
    }
    return throwable.stackTrace.any { frame -> frame.className.startsWith(GMS_FRAME_CLASS_PREFIX) }
}

// This is not stock AOSP: neither android11-release nor current main MediaCodec has a
// DisplayListener, so the Shield's Android 11 firmware carries a vendor customization that
// registers one per video codec. Its onDisplayChanged looks up the changing display's DisplayInfo
// and calls getMode() on it without a null check. While a display is going away or switching
// mode - an HDMI renegotiation, the TV changing resolution, or a requested display mode switch -
// that lookup can come back null, and the NPE lands on the handler thread dispatching to that
// listener, with no app frame in it, taking the process down in the middle of playback. That
// dispatch thread dies with the crash; a later codec could register a fresh listener and hit the
// same bug, but playback is unaffected either way and the app registers no display listener of
// its own.
internal fun isMediaCodecDisplayChangedBug(throwable: Throwable): Boolean {
    if (throwable !is NullPointerException) return false
    if (throwable.message?.contains(DISPLAY_INFO_GET_MODE) != true) return false
    return throwable.stackTrace.any { frame ->
        frame.className.startsWith(MEDIA_CODEC_DISPLAY_FRAME_CLASS_PREFIX) &&
            frame.methodName == MEDIA_CODEC_DISPLAY_FRAME_METHOD
    }
}

// When Firebase Analytics' Measurement client connects to Play Services and registers its
// listener, GMS checks the caller's signing certificate and can reject it with this
// SecurityException, thrown on a GMS handler thread with no app frame. The SHA-256 in the message
// matches neither our upload keys nor the debug key, consistent with Play App Signing re-signing;
// the same signature is reported across stock devices and unrelated apps since April 2026
// (firebase-android-sdk#8079), which points at a GMS-side change rather than a tampered APK. The
// thread dies with the crash, the Measurement connection is degraded for the session, and GMS can
// start a new handler thread and retry, so this one is capped like the other GMS crash below.
internal fun isGmsCertificateRejectedBug(throwable: Throwable): Boolean {
    if (throwable !is SecurityException) return false
    val message = throwable.message ?: return false
    if (!message.contains(GOOGLE_CERTIFICATES_RESULT) ||
        !message.contains(GOOGLE_CERTIFICATES_NOT_ALLOWED) ||
        !message.contains(GOOGLE_CERTIFICATES_PKG)
    ) {
        return false
    }
    return throwable.stackTrace.any { frame -> frame.className.startsWith(GMS_MEASUREMENT_FRAME_CLASS_PREFIX) }
}

// While input is being delivered on the main thread, the framework asks the input method service
// to react to the input source changing. On Shield firmware that server-side handling switches to
// the vendor Beyonder IME and calls setInputMethod with the client's token, which is null here, so
// calledWithValidTokenLocked throws "token must not be null" back into the client and the
// exception unwinds the main looper. The app never touches InputMethodManager itself, and that
// input event is lost either way, so staying alive loses nothing. Note this is a different crash
// from DreamService's own "token must not be null": the frames below pin it to the IME path.
internal fun isInputMethodTokenBug(throwable: Throwable): Boolean {
    if (throwable !is IllegalArgumentException) return false
    if (throwable.message?.startsWith(TOKEN_MUST_NOT_BE_NULL) != true) return false
    val hasInputMethodFrame =
        throwable.stackTrace.any { frame ->
            frame.methodName == HANDLE_INPUT_SOURCE_CHANGE_METHOD &&
                (
                    frame.className == INPUT_METHOD_MANAGER_CLASS ||
                        frame.className.startsWith(INPUT_METHOD_MANAGER_PROXY_CLASS_PREFIX)
                )
        }
    if (!hasInputMethodFrame) return false

    // The server frames arrive as the message of a RemoteException cause rather than as its stack.
    val rendered = throwable.stackTraceToString()
    return rendered.contains(CALLED_WITH_VALID_TOKEN_FRAME) || rendered.contains(BEYONDER_IME_FRAME)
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
    private enum class PlatformBug {
        WAKE_LOCK,
        AUDIO_PORT,
        GMS_UNSAFE_INTENT,
        MEDIA_CODEC_DISPLAY_CHANGED,
        GMS_CERTIFICATE_REJECTED,
        INPUT_METHOD_TOKEN,
    }

    // The wake lock and input method token crashes arrive after ActivityThread.main() has already
    // unwound and taking the looper over is a big step, so they are only swallowed a few times.
    // The audio port crash is
    // swallowed every time with no cap: each one ends the framework's audio port handler thread, so
    // it cannot repeat in a loop, and a teardown really can produce two of them milliseconds apart
    // (the video player and then the music player both drop their audio device callback). The
    // MediaCodec display crash is uncapped for a similar reason: each one ends the handler thread
    // dispatching to that codec's listener, so it cannot tight-loop - a later codec may register
    // again and crash again, but only once per registration, at the cost of one non-fatal each.
    // The GMS crashes end a handler thread too, but GMS can start a new one and retry the
    // connection, so they are capped like the wake lock crash.
    private const val MAX_WAKE_LOCK_SWALLOWED = 5
    private const val MAX_GMS_UNSAFE_INTENT_SWALLOWED = 5
    private const val MAX_GMS_CERTIFICATE_SWALLOWED = 5
    private const val MAX_INPUT_METHOD_TOKEN_SWALLOWED = 5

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
    private var gmsUnsafeIntentSwallowed = 0
    private var gmsCertificateSwallowed = 0
    private var inputMethodTokenSwallowed = 0

    // Describes the handler chain, for the runtime test harness and bug reports.
    internal fun chainDescription(): String {
        val outermost = Thread.getDefaultUncaughtExceptionHandler() === handler
        val next = nextHandler?.javaClass?.name ?: "none"
        val previous = previousHandler?.javaClass?.name ?: "none"
        return "outermost=$outermost next=$next previous=$previous"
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
            // The non-main-thread crashes are thrown on framework handler threads, which just end.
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

            PlatformBug.GMS_UNSAFE_INTENT -> {
                Timber.e(
                    throwable,
                    "Ignoring Play Services crash from a framework without permitUnsafeIntentLaunch() (%d of %d)",
                    gmsUnsafeIntentSwallowed,
                    MAX_GMS_UNSAFE_INTENT_SWALLOWED,
                )
            }

            PlatformBug.MEDIA_CODEC_DISPLAY_CHANGED -> {
                Timber.e(
                    throwable,
                    "Ignoring platform MediaCodec display changed crash, that listener's handler thread ends",
                )
            }

            PlatformBug.GMS_CERTIFICATE_REJECTED -> {
                Timber.e(
                    throwable,
                    "Ignoring Play Services certificate rejection crash (%d of %d), analytics measurement is degraded",
                    gmsCertificateSwallowed,
                    MAX_GMS_CERTIFICATE_SWALLOWED,
                )
            }

            PlatformBug.INPUT_METHOD_TOKEN -> {
                Timber.e(
                    throwable,
                    "Ignoring platform input method token crash (%d of %d), that input event is dropped",
                    inputMethodTokenSwallowed,
                    MAX_INPUT_METHOD_TOKEN_SWALLOWED,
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
            isGmsUnsafeIntentBug(throwable) -> PlatformBug.GMS_UNSAFE_INTENT
            isMediaCodecDisplayChangedBug(throwable) -> PlatformBug.MEDIA_CODEC_DISPLAY_CHANGED
            isGmsCertificateRejectedBug(throwable) -> PlatformBug.GMS_CERTIFICATE_REJECTED
            isInputMethodTokenBug(throwable) -> PlatformBug.INPUT_METHOD_TOKEN
            else -> null
        }

    /** Checks the budget for this kind of crash and records the swallow when there is room left. */
    private fun claimSwallow(
        thread: Thread,
        bug: PlatformBug,
    ): Boolean =
        when (bug) {
            PlatformBug.AUDIO_PORT, PlatformBug.MEDIA_CODEC_DISPLAY_CHANGED -> {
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

            PlatformBug.GMS_UNSAFE_INTENT -> {
                if (gmsUnsafeIntentSwallowed >= MAX_GMS_UNSAFE_INTENT_SWALLOWED) {
                    false
                } else {
                    gmsUnsafeIntentSwallowed++
                    true
                }
            }

            PlatformBug.GMS_CERTIFICATE_REJECTED -> {
                if (gmsCertificateSwallowed >= MAX_GMS_CERTIFICATE_SWALLOWED) {
                    false
                } else {
                    gmsCertificateSwallowed++
                    true
                }
            }

            PlatformBug.INPUT_METHOD_TOKEN -> {
                if (thread !== Looper.getMainLooper().thread ||
                    inputMethodTokenSwallowed >= MAX_INPUT_METHOD_TOKEN_SWALLOWED
                ) {
                    false
                } else {
                    inputMethodTokenSwallowed++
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
