package com.neilturner.aerialviews.data.screensaver

import android.content.Context
import android.provider.Settings
import com.neilturner.aerialviews.data.screensaver.adb.AdbShellClient
import com.neilturner.aerialviews.data.screensaver.adb.shellCommand
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes to the device's settings store.
 *
 * A port rather than a direct [Settings] dependency so the write path can be unit tested on the
 * JVM, where the Android framework is not mocked.
 *
 * Values are strings and null means "delete the key", because `screen_off_timeout` can legitimately
 * be unset and restoring "unset" by writing `0` would mean "screen off immediately". Everything is
 * written as a string since `Settings.Secure.putInt` is itself just a string write.
 */
interface SettingsTransport {
    /**
     * Writes [value] to the secure setting [key], or deletes the key when [value] is null.
     *
     * Implementations must throw [SecurityException] when the calling process lacks the required
     * permission, so the caller can distinguish a rejected write from a successful one.
     */
    suspend fun writeSecure(
        key: String,
        value: String?,
    )

    /** Writes [value] to the system setting [key], or deletes the key when [value] is null. */
    suspend fun writeSystem(
        key: String,
        value: String?,
    )
}

/**
 * The production [SettingsTransport], backed by [Settings.Secure] and [Settings.System].
 *
 * Throws [SecurityException] when the calling process lacks `WRITE_SECURE_SETTINGS` or
 * `WRITE_SETTINGS`, which is how a revoked permission surfaces to the writer.
 */
class DirectSettingsTransport(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SettingsTransport {
    private val resolver = context.applicationContext.contentResolver

    override suspend fun writeSecure(
        key: String,
        value: String?,
    ) {
        withContext(ioDispatcher) {
            Settings.Secure.putString(resolver, key, value)
        }
    }

    override suspend fun writeSystem(
        key: String,
        value: String?,
    ) {
        withContext(ioDispatcher) {
            Settings.System.putString(resolver, key, value)
        }
    }
}

/**
 * Writes the same settings through an ADB shell, for when the app does not hold the direct-write
 * permissions.
 *
 * Every argument is quoted: the component name in `screensaver_components` comes from another app,
 * and a value containing a space or a semicolon would otherwise become a second command.
 */
class AdbSettingsTransport(
    private val shellClient: AdbShellClient,
) : SettingsTransport {
    override suspend fun writeSecure(
        key: String,
        value: String?,
    ) {
        shellClient.run(command("secure", key, value))
    }

    override suspend fun writeSystem(
        key: String,
        value: String?,
    ) {
        shellClient.run(command("system", key, value))
    }

    private fun command(
        namespace: String,
        key: String,
        value: String?,
    ): String =
        if (value == null) {
            shellCommand("settings delete $namespace", key)
        } else {
            shellCommand("settings put $namespace", key, value)
        }
}
