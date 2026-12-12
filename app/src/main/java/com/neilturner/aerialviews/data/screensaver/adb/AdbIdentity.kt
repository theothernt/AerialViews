package com.neilturner.aerialviews.data.screensaver.adb

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.security.PrivateKey
import java.security.cert.Certificate

/**
 * This app's ADB identity.
 *
 * A process singleton: a second instance would present a different key and force the user through
 * the approval prompt again.
 */
class AdbIdentity private constructor(
    context: Context,
) : AbsAdbConnectionManager() {
    private val credentials =
        AdbCredentials(context.applicationContext.filesDir, DEVICE_NAME)

    init {
        api = Build.VERSION.SDK_INT
    }

    override fun getPrivateKey(): PrivateKey = credentials.privateKey

    override fun getCertificate(): Certificate = credentials.certificate

    override fun getDeviceName(): String = DEVICE_NAME

    companion object {
        private const val DEVICE_NAME = "Aerial Views"

        @Volatile
        private var instance: AdbIdentity? = null

        fun get(context: Context): AdbIdentity =
            instance ?: synchronized(this) {
                instance ?: AdbIdentity(context).also { instance = it }
            }
    }
}
