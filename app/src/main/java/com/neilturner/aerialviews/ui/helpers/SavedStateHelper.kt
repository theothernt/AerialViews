package com.neilturner.aerialviews.ui.helpers

import android.os.BadParcelableException
import android.os.Bundle
import android.os.Parcel
import timber.log.Timber

private const val MAX_DEPTH = 4

object SavedStateHelper {
    // Diagnostic: saved instance state is sent to system_server in one Binder transaction, which
    // fails above roughly 1MB, so the size of each key is what decides whether an activity can be
    // stopped at all. Sizes come from parcelling the value on its own, not from walking it, so a
    // key holding a framework parcelable is measured as the framework writes it.
    fun logSize(
        tag: String,
        state: Bundle,
        extra: String = "",
    ) {
        Timber.i("$tag: saved state is ${state.parcelSize()} bytes $extra")
        state.describe(1).forEach { Timber.i("$tag: $it") }
    }

    private fun Bundle.describe(depth: Int): List<String> {
        if (depth > MAX_DEPTH) return emptyList()
        val indent = "  ".repeat(depth)
        return keySet()
            .map { key ->
                val value = runCatching { get(key) }.getOrNull()
                Triple(key, value.parcelSize(), value)
            }.sortedByDescending { it.second }
            .flatMap { (key, size, value) ->
                buildList {
                    add("$indent$key = $size bytes (${value?.javaClass?.name ?: "unreadable"})")
                    if (value is Bundle) addAll(value.describe(depth + 1))
                }
            }
    }

    private fun Any?.parcelSize(): Int {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeValue(this)
            parcel.dataSize()
        } catch (ex: Exception) {
            -1
        } finally {
            parcel.recycle()
        }
    }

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
