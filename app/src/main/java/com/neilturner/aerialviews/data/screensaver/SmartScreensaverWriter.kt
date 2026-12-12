package com.neilturner.aerialviews.data.screensaver

/**
 * Writes directly when the app holds the direct-write permissions, and over an ADB shell otherwise.
 *
 * The choice is made at write time rather than at construction, so a permission granted after the
 * app started (via the one-time ADB `pm grant` flow) takes effect on the very next write without
 * anything needing to be rebuilt.
 */
class SmartScreensaverWriter(
    private val directTransport: SettingsTransport,
    private val adbTransport: SettingsTransport,
    private val capability: SettingsWriteCapability,
    private val device: ScreensaverDevice,
) : ScreensaverWriter {
    private fun choose(): ScreensaverWriter =
        TransportScreensaverWriter(
            if (capability.canWriteDirectly()) directTransport else adbTransport,
            device,
        )

    override suspend fun setActive(component: String): ScreensaverUpdateResult = choose().setActive(component)

    override suspend fun setTimeoutMillis(millis: Int): ScreensaverUpdateResult = choose().setTimeoutMillis(millis)

    override suspend fun restore(snapshot: ScreensaverSnapshot): ScreensaverUpdateResult = choose().restore(snapshot)
}
