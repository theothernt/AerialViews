package com.neilturner.aerialviews.data.screensaver

import android.content.Context
import com.neilturner.aerialviews.data.screensaver.adb.AdbIdentity
import com.neilturner.aerialviews.data.screensaver.adb.LibAdbAccessManager
import com.neilturner.aerialviews.data.screensaver.adb.LibAdbShellClient
import com.neilturner.aerialviews.ui.screensaver.DreamActivity

/**
 * Manual composition root for the default-screensaver feature, since the project has no DI
 * framework.
 *
 * A process singleton because [AdbIdentity] must be one: a second identity would present a
 * different key and force the user through the approval prompt again.
 */
class ScreensaverServices private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext

    /**
     * The manifest declares the dream as `.ui.screensaver.DreamActivity`, which resolves against
     * the namespace rather than the application ID, so the class name carries no `.debug` suffix
     * even though the package does.
     */
    val ownComponent = DreamComponent(appContext.packageName, DreamActivity::class.java.name)

    private val identity by lazy { AdbIdentity.get(appContext) }

    private val accessManager by lazy { LibAdbAccessManager(identity, appContext.packageName) }

    private val shellClient by lazy { LibAdbShellClient(identity, accessManager) }

    private val device by lazy { AndroidScreensaverDevice(appContext) }

    private val capability by lazy { AndroidSettingsWriteCapability(appContext) }

    private val snapshotStore by lazy { KotprefScreensaverSnapshotStore() }

    val settingsManager by lazy {
        ScreensaverSettingsManager(
            ownComponent = ownComponent,
            device = device,
            writer =
                SmartScreensaverWriter(
                    directTransport = DirectSettingsTransport(appContext),
                    adbTransport = AdbSettingsTransport(shellClient),
                    capability = capability,
                    device = device,
                ),
            capability = capability,
            snapshotStore = snapshotStore,
            accessManager = accessManager,
        )
    }

    companion object {
        @Volatile
        private var instance: ScreensaverServices? = null

        fun get(context: Context): ScreensaverServices =
            instance ?: synchronized(this) {
                instance ?: ScreensaverServices(context).also { instance = it }
            }
    }
}
