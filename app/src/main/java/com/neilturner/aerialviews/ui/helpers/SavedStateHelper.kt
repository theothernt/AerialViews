package com.neilturner.aerialviews.ui.helpers

import android.os.BadParcelableException
import android.os.Bundle
import timber.log.Timber

object SavedStateHelper {
    // Saved instance state is parcelled with class names inside it, and R8 gives the same class a
    // different obfuscated name in every build. State saved by one build and restored by the next
    // (which happens when a task outlives the app's process across an update) therefore asks the
    // new build for a class that does not exist, and FragmentActivity throws BadParcelableException
    // from super.onCreate() before an activity's own code can run. Reading the bundle first forces
    // the parcel to be decoded while the failure can still be caught, so the stale state can be
    // dropped and the activity can start from scratch instead of crashing on launch.
    fun dropUnreadable(savedInstanceState: Bundle?): Bundle? {
        if (savedInstanceState == null) return null

        return if (savedInstanceState.hasUnreadableValue()) {
            Timber.w("Discarding saved instance state that references classes from another build")
            null
        } else {
            savedInstanceState
        }
    }

    private fun Bundle.hasUnreadableValue(): Boolean =
        try {
            keySet().any { key ->
                val value = get(key)
                value is Bundle && value.hasUnreadableValue()
            }
        } catch (ex: BadParcelableException) {
            true
        }
}
