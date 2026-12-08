package com.neilturner.aerialviews.updates

import com.neilturner.aerialviews.BuildConfig

/**
 * The in-app updater only ships in the GitHub flavour.
 *
 * This must stay a compile time constant: R8 folds it away, and with every call site gated on it
 * the whole updater is stripped from the release builds of every other flavour.
 */
object UpdateFeature {
    const val ENABLED: Boolean = BuildConfig.UPDATES_ENABLED
}
