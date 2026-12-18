package com.neilturner.aerialviews.ui.screensaver

import android.annotation.SuppressLint
import android.content.Intent
import android.service.dreams.DreamService
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.ui.helpers.InputHelper
import com.neilturner.aerialviews.ui.helpers.LocaleHelper
import com.neilturner.aerialviews.ui.helpers.WindowHelper.hideSystemUI
import com.neilturner.aerialviews.ui.screensaver.xml.ScreenController
import com.neilturner.aerialviews.utils.DreamTiming
import com.neilturner.aerialviews.utils.FirebaseHelper
import com.neilturner.aerialviews.utils.PlatformCrashGuard
import timber.log.Timber

class DreamActivity :
    DreamService(),
    LifecycleOwner,
    SavedStateRegistryOwner {
    companion object {
        // The dream that handed playback over to an activity and is still holding the screen on,
        // so the activity can dismiss it when the viewer exits
        private var activeHandoffDream: DreamActivity? = null

        fun dismissHandoffDream() {
            val dream = activeHandoffDream ?: return
            activeHandoffDream = null
            try {
                dream.wakeUp()
            } catch (e: Exception) {
                Timber.d(e, "Dream already gone when dismissing after handoff")
            }
        }
    }

    private lateinit var screenController: ScreenController

    // Set when the dream window turned out to be unusable on this device, so the screensaver is
    // handed over to an activity instead of playing in the dream.
    internal var handOverToActivity = false

    // Compose needs a LifecycleOwner and SavedStateRegistryOwner above the ComposeView, and a
    // DreamService provides neither. TestActivity gets both from AppCompatActivity.
    // Not a val: a registry that has reached DESTROYED can never move again, and a dream window can
    // be attached a second time (see attachSavedStateAndLifecycle).
    private var lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    @SuppressLint("AppBundleLocaleChanges")
    override fun onAttachedToWindow() {
        DreamTiming.mark("dream.attach")
        super.onAttachedToWindow()
        // Crashlytics installs its handler from a background thread soon after the process starts,
        // so it can end up on top of the guard installed by AerialApp. Put the guard back on top
        // now that the app is up and before any player is released, so a swallowed platform crash
        // is recorded as a non-fatal instead of a fatal.
        PlatformCrashGuard.install()
        // Setup
        isFullscreen = true
        isInteractive = true

        // Must happen before setContentView() below: AbstractComposeView resolves the view-tree
        // owners when it attaches, and throws if there are none.
        attachSavedStateAndLifecycle()

        // Some TVs (eg. Philips OLEDs) classify any 3rd-party dream as an on-screen display and
        // drop their own burn-in screensaver over it after a few minutes, whatever the dream shows.
        // Handing off to a normal activity makes them treat it as video playback instead.
        if (GeneralPrefs.runAsActivity) {
            Timber.i("Handing off to an activity instead of playing in the dream")
            return
        }

        // Hide system UI on phones.
        // The dream window is not available on every device: some builds (eg. the SWTV-20AE-PRO
        // on Android 10) ship a DreamService without getWindow(), and the first call to it throws
        // a NoSuchMethodError - a LinkageError, so a catch of Exception does not see it. The
        // system UI is only hidden on phones, so a device without the window is not worth a crash.
        try {
            window?.let { hideSystemUI(it) }
        } catch (t: Throwable) {
            Timber.w(t, "Could not hide the system UI - this device has no dream window")
        }

        if (this::screenController.isInitialized) {
            Timber.d("onAttachedToWindow called again with an active screenController - releasing it first")
            screenController.stop()
        }

        DreamTiming.start("launch")
        // Start playback, etc
        screenController =
            if (GeneralPrefs.localeScreensaver.startsWith("default")) {
                ScreenController(this)
            } else {
                val altContext = LocaleHelper.alternateLocale(this, GeneralPrefs.localeScreensaver)
                ScreenController(altContext)
            }

        // The owners go on the content view, which is an ancestor of the Compose views: the decor
        // view needs the dream window, and asking the dream for its window is what crashed the app
        // on the devices that do not have one.
        installViewTreeOwners(screenController.view)

        try {
            setContentView(screenController.view)
        } catch (t: Throwable) {
            // DreamService.setContentView() is built on getWindow(), so a device without it cannot
            // show a dream at all. Hand over to the activity instead of taking the process down.
            Timber.e(t, "The dream window is unusable, handing over to the activity instead")
            handOverToActivity = true
            screenController.stop()
        }
        DreamTiming.mark("dream.contentView")

        if (!handOverToActivity) {
            InputHelper.setupGestureListener(
                context = this,
                controller = screenController,
                exit = ::altWakeUp,
            )
        }
    }

    /**
     * Creates the lifecycle and restores the saved state, so the Compose views have owners before
     * they attach.
     *
     * [onAttachedToWindow] can run again on the same instance (the guard below logs that case), and
     * `SavedStateRegistry.performRestore` throws if it is called twice. Restoring and creating are
     * therefore each done at most once, and creating is skipped if the lifecycle has already moved
     * past CREATED (a plain ON_CREATE event would walk it back down).
     *
     * [onDetachedFromWindow] destroys this lifecycle. If the system attaches the window of this same
     * dream again, the destroyed registry cannot be reused - sending ON_CREATE threw
     * `IllegalStateException: State is 'DESTROYED' and cannot be moved to CREATED` - so it is
     * replaced, exactly as a freshly created DreamService instance would have been.
     */
    internal fun attachSavedStateAndLifecycle() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) {
            Timber.d("Lifecycle was destroyed with the previous window — creating a new one")
            lifecycleRegistry = LifecycleRegistry(this)
        }
        if (!savedStateRegistry.isRestored && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            savedStateRegistryController.performRestore(null)
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }
    }

    /**
     * Gives the Compose views a lifecycle and a saved-state owner.
     *
     * The owners go on the content view, which is an ancestor of the Compose views, and not on
     * window.decorView: the decor view needs the dream window, and some devices have no dream
     * window to ask for - see [onAttachedToWindow].
     */
    private fun installViewTreeOwners(contentView: View) {
        contentView.setViewTreeLifecycleOwner(this)
        contentView.setViewTreeSavedStateRegistryOwner(this)
    }

    override fun onWakeUp() {
        try {
            super.onWakeUp()
        } catch (e: Exception) {
            // Doesn't matter
        }
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        // Launched from here rather than onAttachedToWindow, so the dream's window is already
        // showing - an app without a visible window is not allowed to start an activity
        if (GeneralPrefs.runAsActivity || handOverToActivity) {
            if (handOverToActivity) {
                Timber.i("This device has no usable dream window, handing over to an activity")
            }
            startActivity(
                Intent(this, TestActivity::class.java).apply {
                    putExtra(TestActivity.EXTRA_FROM_DREAM, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                },
            )
            // The dream deliberately stays alive underneath, holding the screen on. Ending it here
            // would let the system apply the idle timeout that has already expired and sleep the
            // screen, and the activity cannot hold the screen itself until its window is visible,
            // which it is not while the dream is on top. The activity dismisses it on exit.
            activeHandoffDream = this
            return
        }

        FirebaseHelper.analyticsScreenView("Screensaver", this)
        // Start playback, etc
    }

    private fun altWakeUp(exitApp: Boolean) {
        if (exitApp) wakeUp()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        try {
            super.dispatchTouchEvent(event)
        } catch (e: SecurityException) {
            // Android bug: DreamService internally reads a restricted settings key
            // on Android 12+. Safe to swallow — touch handling may be degraded
            // but the dream will continue running.
            true
        }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (this::screenController.isInitialized &&
            InputHelper.handleKeyEvent(event, screenController, ::altWakeUp)
        ) {
            return true
        }

        return try {
            super.dispatchKeyEvent(event)
        } catch (e: SecurityException) {
            // Android bug: some OEM builds require BROADCAST_CLOSE_SYSTEM_DIALOGS
            // for the fallback event handler's sendCloseSystemWindows() call.
            // Safe to swallow — this only fires for keys we don't already handle.
            true
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (InputHelper.handleGenericMotionEvent(event, ::altWakeUp)) {
            return true
        }

        return try {
            super.dispatchGenericMotionEvent(event)
        } catch (e: SecurityException) {
            // Ignore the restricted setting access error
            false
        }
    }

    override fun onDreamingStopped() {
        // The guard is put back on top here, and not only at dream start: this runs long after
        // Firebase installs its own crash handler, so the race is settled, and it is the last
        // moment before the players are released - the point where ExoPlayer drops its audio
        // device callback and the framework can throw the audio port crash.
        PlatformCrashGuard.install()
        DreamTiming.mark("dream.stop")
        Timber.d("onDreamingStopped")
        if (activeHandoffDream === this) {
            activeHandoffDream = null
        }
        // Stop playback, animations, etc
        if (this::screenController.isInitialized) {
            screenController.stop()
        }
        // Guarded because a dream that never reached onDreamingStarted() has nothing to pause,
        // and LifecycleRegistry rejects events that would move the state backwards.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        Timber.d("onDetachedFromWindow")
        if (this::screenController.isInitialized) {
            screenController.stop()
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        super.onDetachedFromWindow()
    }
}
