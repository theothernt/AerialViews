package com.neilturner.aerialviews.data.screensaver

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Whether the app can write the screensaver settings directly, without ADB.
 *
 * [canWriteDirectly] is true only when the app holds both `WRITE_SECURE_SETTINGS` (for
 * `screensaver_components` and `screensaver_enabled`) and `WRITE_SETTINGS` (for
 * `screen_off_timeout`). These are `signature|privileged|development` permissions, so a normal app
 * cannot obtain them at runtime — they must be granted via `pm grant` / `appops set` from an ADB
 * shell, which is what makes the one-time ADB connection a bridge to permanent direct writes.
 */
interface SettingsWriteCapability {
    fun canWriteDirectly(): Boolean
}

class AndroidSettingsWriteCapability(
    private val context: Context,
) : SettingsWriteCapability {
    /**
     * `WRITE_SETTINGS` is checked via [Settings.System.canWrite] rather than
     * `checkSelfPermission`, because on Android 12+ it is managed by the
     * `ROLE_CHANGE_SYSTEM_SETTINGS` role and `checkSelfPermission` always returns `DENIED` even
     * when the appops is set to allow.
     */
    override fun canWriteDirectly(): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED &&
            Settings.System.canWrite(context)
}
