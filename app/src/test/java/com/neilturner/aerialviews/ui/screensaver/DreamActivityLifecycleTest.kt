package com.neilturner.aerialviews.ui.screensaver

import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Compose lifecycle of a dream that is handed a second window.
 *
 * The dream's window lives in the framework's DreamActivity, which the same DreamService can be
 * given again after the previous one detached. Detaching destroys the lifecycle registry, and a
 * destroyed registry cannot be moved back to CREATED - doing so threw
 * `IllegalStateException: State is 'DESTROYED' and cannot be moved to CREATED` from
 * onAttachedToWindow, crashing the dream (and the process) before anything was drawn.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DreamActivityLifecycleTest {
    @Test
    fun `a re-attached window gets a lifecycle that was not destroyed with the first`() {
        val dream = Robolectric.buildService(DreamActivity::class.java).create().get()

        dream.attachSavedStateAndLifecycle()
        assertEquals(Lifecycle.State.CREATED, dream.lifecycle.currentState)

        // The first window goes away, as it does when the system re-attaches the dream
        dream.onDetachedFromWindow()
        assertEquals(Lifecycle.State.DESTROYED, dream.lifecycle.currentState)

        dream.attachSavedStateAndLifecycle()
        assertEquals(Lifecycle.State.CREATED, dream.lifecycle.currentState)
    }
}
