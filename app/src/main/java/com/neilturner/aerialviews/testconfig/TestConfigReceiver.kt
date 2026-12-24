package com.neilturner.aerialviews.testconfig

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Process
import android.util.Log
import com.neilturner.aerialviews.utils.PlatformCrashGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

/**
 * Applies a runtime test configuration to the app preferences.
 *
 * The receiver is disabled in the manifest so that it is inert in normal builds. Enable it on a
 * test device with:
 *
 * ```
 * adb shell pm enable com.neilturner.aerialviews/com.neilturner.aerialviews.testconfig.TestConfigReceiver
 * ```
 *
 * Apply a config with:
 *
 * ```
 * adb shell am broadcast -n com.neilturner.aerialviews/com.neilturner.aerialviews.testconfig.TestConfigReceiver \
 *   -a com.neilturner.aerialviews.testconfig.APPLY \
 *   --es path /sdcard/Android/data/com.neilturner.aerialviews/files/test-config.json
 * ```
 *
 * Pass `--ez partial true` to apply only [TestConfig.general] and leave the providers, media
 * selections and button mappings untouched. Full configs reset every provider they do not name,
 * which is not wanted when a benchmark only needs one preference flipped on a real device.
 */
class TestConfigReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val callingUid = Binder.getCallingUid()
        if (callingUid != Process.SHELL_UID && callingUid != Process.ROOT_UID && callingUid != Process.myUid()) {
            Timber.w("TestConfigReceiver: ignoring request from uid $callingUid")
            return
        }

        intent.getStringExtra(EXTRA_CRASH)?.let { name ->
            throwTestCrash(name)
            return
        }

        val json =
            intent.getStringExtra(EXTRA_JSON)
                ?: intent.getStringExtra(EXTRA_PATH)?.let { path -> readConfig(context, path) }

        if (json.isNullOrBlank()) {
            Timber.e("TestConfigReceiver: no config supplied")
            return
        }

        runCatching {
            val config = TestConfig.parse(json)
            val partial = intent.getBooleanExtra(EXTRA_PARTIAL, false)
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val summary = TestConfigApplier.apply(context, config, partial)
                    Log.i(APPLIED_LOG_TAG, "applied $summary")
                } catch (ex: Exception) {
                    Log.e(APPLIED_LOG_TAG, "failed ${config.name.ifBlank { "unnamed" }}", ex)
                    Timber.e(ex, "TestConfigReceiver: failed to apply config")
                } finally {
                    pendingResult.finish()
                }
            }
        }.onFailure { ex ->
            Timber.e(ex, "TestConfigReceiver: failed to apply config")
        }
    }

    /**
     * Throws a platform crash on a worker thread so that [PlatformCrashGuard] can be checked on a
     * real device. Only reachable in a build made with `-PtestConfig=true`, and only from the
     * shell. The guard is put back on top here first, exactly as the dream does before it releases
     * its players, so Crashlytics sits below the guard when the crash is thrown.
     */
    private fun throwTestCrash(name: String) {
        val crash =
            when (name) {
                CRASH_AUDIO_PORT -> {
                    audioPortCrash()
                }

                CRASH_MEDIA_CODEC_DISPLAY -> {
                    mediaCodecDisplayCrash()
                }

                CRASH_GMS_CERTIFICATES -> {
                    gmsCertificateCrash()
                }

                else -> {
                    Timber.e("TestConfigReceiver: unknown crash '$name'")
                    return
                }
            }

        PlatformCrashGuard.install()
        Timber.i("TestConfigReceiver: crash chain %s", PlatformCrashGuard.chainDescription())
        Timber.i("TestConfigReceiver: throwing the %s crash on a worker thread", name)
        Thread({ throw crash }, "test-$name").start()
    }

    // Same shape as the framework bug: an NPE with no app frame, thrown on DisplayManagerGlobal's
    // handler thread when MediaCodec dereferences the null DisplayInfo for a changing display.
    private fun mediaCodecDisplayCrash(): NullPointerException =
        NullPointerException(
            $$"Attempt to invoke virtual method 'android.view.Display$Mode android.view.DisplayInfo.getMode()' " +
                "on a null object reference",
        ).apply {
            stackTrace =
                arrayOf(
                    StackTraceElement(
                        $$"android.media.MediaCodec$1",
                        "onDisplayChanged",
                        "MediaCodec.java",
                        2143,
                    ),
                    StackTraceElement(
                        $$"android.hardware.display.DisplayManagerGlobal$DisplayListenerDelegate",
                        "handleMessage",
                        "DisplayManagerGlobal.java",
                        736,
                    ),
                    StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 106),
                    StackTraceElement("android.os.Looper", "loop", "Looper.java", 223),
                    StackTraceElement("android.os.HandlerThread", "run", "HandlerThread.java", 67),
                )
        }

    // Same shape as the GMS bug: a SecurityException with no app frame, thrown on a GMS handler
    // thread when Measurement's certificate check rejects the caller.
    private fun gmsCertificateCrash(): SecurityException =
        SecurityException(
            "GoogleCertificatesRslt: not allowed: pkg=com.neilturner.aerialviews, " +
                "sha256=[24a21f5ca798baf07cd2150df736017ca68c457936be08bcd755a6853512bd26], " +
                "atk=false, ver=265031112.true (go/gsrlt)",
        ).apply {
            stackTrace =
                arrayOf(
                    StackTraceElement(
                        "android.os.Parcel",
                        "createException",
                        "Parcel.java",
                        2072,
                    ),
                    StackTraceElement(
                        "com.google.android.gms.internal.measurement.zzbl",
                        "zzc",
                        "com.google.android.gms:play-services-measurement-base@@23.2.0",
                        3,
                    ),
                    StackTraceElement(
                        "com.google.android.gms.common.api.internal.zabq",
                        "onConnected",
                        "com.google.android.gms:play-services-base@@18.4.0",
                        2,
                    ),
                    StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 107),
                    StackTraceElement("android.os.Looper", "loop", "Looper.java", 214),
                    StackTraceElement("android.os.HandlerThread", "run", "HandlerThread.java", 67),
                )
        }

    // Same shape as the framework bug: an NPE with no app frame, thrown on the audio port handler
    // thread when AudioManager's listener has already been cleared.
    private fun audioPortCrash(): NullPointerException =
        NullPointerException(
            $$"Attempt to invoke interface method 'void android.media.AudioManager$OnAudioPortUpdateListener" +
                ".onAudioPatchListUpdate(android.media.AudioPatch[])' on a null object reference",
        ).apply {
            stackTrace =
                arrayOf(
                    StackTraceElement(
                        $$"android.media.AudioPortEventHandler$1",
                        "handleMessage",
                        "AudioPortEventHandler.java",
                        122,
                    ),
                    StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 107),
                    StackTraceElement("android.os.Looper", "loop", "Looper.java", 214),
                    StackTraceElement("android.os.HandlerThread", "run", "HandlerThread.java", 67),
                )
        }

    private fun readConfig(
        context: Context,
        path: String,
    ): String? {
        val file = File(path)
        if (!file.exists()) {
            Timber.e("TestConfigReceiver: config file not found: $path")
            return null
        }
        if (!isInAppStorage(context, file)) {
            Timber.e("TestConfigReceiver: refusing to read config outside of the app storage: $path")
            return null
        }
        return runCatching { file.readText() }.getOrElse { ex ->
            Timber.e(ex, "TestConfigReceiver: failed to read config file: $path")
            null
        }
    }

    private fun isInAppStorage(
        context: Context,
        file: File,
    ): Boolean {
        val roots = listOfNotNull(context.getExternalFilesDir(null), context.filesDir)
        val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return false
        return roots.any { root ->
            val rootPath = runCatching { root.canonicalPath }.getOrNull() ?: return@any false
            canonical == rootPath || canonical.startsWith("$rootPath${File.separator}")
        }
    }

    companion object {
        /** Unconditional log marker so an instrumentation harness can wait for an apply to finish. */
        const val APPLIED_LOG_TAG = "AerialTestConfig"
        const val ACTION = "com.neilturner.aerialviews.testconfig.APPLY"
        const val EXTRA_JSON = "json"
        const val EXTRA_PATH = "path"
        const val EXTRA_PARTIAL = "partial"
        const val EXTRA_CRASH = "crash"
        const val CRASH_AUDIO_PORT = "audioPort"
        const val CRASH_MEDIA_CODEC_DISPLAY = "mediaCodecDisplay"
        const val CRASH_GMS_CERTIFICATES = "gmsCertificates"
    }
}
