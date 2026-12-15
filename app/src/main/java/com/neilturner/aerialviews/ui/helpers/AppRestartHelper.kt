package com.neilturner.aerialviews.ui.helpers

import android.content.Context
import android.content.Intent
import timber.log.Timber

// Some settings (locale, screensaver registration, the screensaver overlay setup) are only read
// at startup, so a change to them needs a full process restart rather than a fragment recreate.
fun Context.restartApplication() {
    try {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        val componentName = intent?.component
        val mainIntent = Intent.makeRestartActivityTask(componentName)
        mainIntent.putExtra("from_app_restart", true)
        startActivity(mainIntent)
        Runtime.getRuntime().exit(0)
    } catch (ex: Exception) {
        Timber.e(ex, "Unable to restart application: ${ex.message}")
    }
}
