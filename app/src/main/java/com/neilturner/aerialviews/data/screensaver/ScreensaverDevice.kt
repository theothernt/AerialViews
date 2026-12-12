package com.neilturner.aerialviews.data.screensaver

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.dreams.DreamService

/**
 * The device-side facts the writer needs before and after a write.
 *
 * A port rather than a direct PackageManager/Settings dependency so the write path can be unit
 * tested, and so validation and verification share one definition of "currently active dream" with
 * the read path.
 */
interface ScreensaverDevice {
    /**
     * Dreams the user has selected in system settings, in the order the platform holds them. The
     * first entry is the one the platform starts; empty when nothing is selected.
     *
     * A list rather than a set: the setting is ordered, and a set would make every selected dream
     * look equally active.
     */
    fun activeDreamComponents(): List<DreamComponent>

    /** Dreams installed on the device that are currently enabled. */
    fun enabledDreamComponents(): Set<DreamComponent>

    /**
     * Whether the screensaver is switched on at all. A selected dream is still inert while this is
     * false, so selecting one has to turn it on as well.
     */
    fun isScreensaverEnabled(): Boolean

    /**
     * How long the device waits before starting the screensaver, in milliseconds, or null when the
     * setting is unset and the platform default applies.
     */
    fun screensaverTimeoutMillis(): Int?

    /** The three settings as the device holds them, for capturing and verifying a restore. */
    fun rawSettings(): ScreensaverSnapshot
}

class AndroidScreensaverDevice(
    context: Context,
) : ScreensaverDevice {
    private val appContext = context.applicationContext

    override fun activeDreamComponents(): List<DreamComponent> = parseDreamComponents(rawSettings().components)

    override fun isScreensaverEnabled(): Boolean = rawSettings().enabled.isEnabledValue()

    override fun screensaverTimeoutMillis(): Int? = rawSettings().timeout?.toIntOrNull()?.takeIf { it > 0 }

    override fun rawSettings(): ScreensaverSnapshot =
        ScreensaverSnapshot(
            components = readSecure(SCREENSAVER_COMPONENTS_SETTING),
            enabled = readSecure(SCREENSAVER_ENABLED_SETTING),
            timeout = readSystem(SCREENSAVER_TIMEOUT_SETTING),
        )

    override fun enabledDreamComponents(): Set<DreamComponent> {
        val packageManager = appContext.packageManager
        return queryDreams(packageManager)
            .mapNotNull { resolveInfo ->
                val info = resolveInfo.serviceInfo ?: return@mapNotNull null
                if (!info.enabled) return@mapNotNull null
                DreamComponent(info.packageName, info.name)
            }.toSet()
    }

    private fun readSecure(key: String): String? = runCatching { Settings.Secure.getString(appContext.contentResolver, key) }.getOrNull()

    private fun readSystem(key: String): String? = runCatching { Settings.System.getString(appContext.contentResolver, key) }.getOrNull()

    private fun queryDreams(packageManager: PackageManager) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentServices(
                Intent(DreamService.SERVICE_INTERFACE),
                PackageManager.ResolveInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentServices(Intent(DreamService.SERVICE_INTERFACE), 0)
        }
}

/**
 * `screensaver_components` holds an ordered, comma separated list of the dreams the user has
 * enabled in system settings; the platform starts the first one. The setting has no public
 * `Settings.Secure` constant.
 *
 * Order is kept, because it is the only thing that says which of several selected dreams is the
 * active one.
 */
internal fun parseDreamComponents(raw: String?): List<DreamComponent> =
    raw
        .orEmpty()
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { DreamComponent.parse(it) }
        .distinct()

/** The value to write back to `screensaver_components`, in priority order. */
internal fun formatDreamComponents(components: List<DreamComponent>): String = components.joinToString(",") { it.flatten() }

/** An unset or unreadable `screensaver_enabled` counts as off, as the platform default does. */
private fun String?.isEnabledValue(): Boolean = this?.toIntOrNull()?.let { it != 0 } ?: false

internal const val SCREENSAVER_COMPONENTS_SETTING = "screensaver_components"
internal const val SCREENSAVER_ENABLED_SETTING = "screensaver_enabled"
internal const val SCREENSAVER_TIMEOUT_SETTING = "screen_off_timeout"
