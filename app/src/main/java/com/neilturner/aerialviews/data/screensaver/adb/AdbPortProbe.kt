package com.neilturner.aerialviews.data.screensaver.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Whether anything is listening for ADB connections on the loopback port.
 *
 * Far more specific than a failed handshake: it answers in about a second rather than after the
 * handshake timeout, so the screen can say what is wrong before it starts a flow that would
 * otherwise sit behind a progress dialog waiting for a prompt that is never coming.
 */
internal suspend fun isAdbPortOpen(
    host: String = ADB_HOST,
    port: Int = ADB_PORT,
    timeoutMillis: Int = 1_000,
): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMillis)
            }
            true
        }.getOrDefault(false)
    }
