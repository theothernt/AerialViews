package com.neilturner.aerialviews.ui.helpers

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.edit
import com.neilturner.aerialviews.BuildConfig
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.utils.toStringOrEmpty
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.StringReader
import java.util.Properties

object PreferenceHelper {
    private const val BACKUP_FILENAME = "backup.avsettings"

    // A settings backup is a few kilobytes. A file manager can hand the app any file at all, so
    // the read is capped instead of letting an accidental "open with" pull a video into memory.
    private const val MAX_BACKUP_BYTES = 256 * 1024

    internal enum class PrefType {
        BOOLEAN,
        FLOAT,
        INT,
        LONG,
        STRING,
        STRING_SET,
        ;

        companion object {
            fun fromValue(value: Any?): PrefType? =
                when (value) {
                    is Boolean -> BOOLEAN
                    is Float -> FLOAT
                    is Int -> INT
                    is Long -> LONG
                    is String -> STRING
                    is Set<*> -> STRING_SET
                    else -> null
                }

            fun fromPrefix(key: String): PrefType? =
                when {
                    key.startsWith("bool_") -> BOOLEAN
                    key.startsWith("float_") -> FLOAT
                    key.startsWith("int_") -> INT
                    key.startsWith("long_") -> LONG
                    key.startsWith("stringset_") -> STRING_SET
                    key.startsWith("string_") -> STRING
                    else -> null
                }
        }
    }

    internal data class BackupEntry(
        val key: String,
        val type: PrefType,
        val value: String,
    )

    private val ignorePrefs =
        listOf(
            "check_for_hevc_support",
        )

    fun exportPreferences(context: Context): String? {
        val prefs = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
        val properties = Properties()

        prefs.all.forEach { (key, value) ->
            if (ignorePrefs.contains(key)) {
                Timber.i("Ignoring key: $key")
                return@forEach
            }

            when (value) {
                is Boolean -> {
                    properties.setProperty("bool_$key", value.toString())
                }

                is Float -> {
                    properties.setProperty("float_$key", value.toString())
                }

                is Int -> {
                    properties.setProperty("int_$key", value.toString())
                }

                is Long -> {
                    properties.setProperty("long_$key", value.toString())
                }

                is String -> {
                    properties.setProperty("string_$key", value)
                }

                is Set<*> -> {
                    val setString = value.joinToString("|||")
                    properties.setProperty("stringset_$key", setString)
                }
            }
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            exportViaMediaStore(context, properties)
        } else {
            exportViaLegacyFile(properties)
        }
    }

    // Android 12+ (API 31+): write to public Documents via MediaStore (no permission needed)
    private fun exportViaMediaStore(
        context: Context,
        properties: Properties,
    ): String? {
        return try {
            val contentResolver = context.contentResolver
            val externalUri = MediaStore.Files.getContentUri("external")

            // Delete any existing backup file to avoid duplicates
            val selection =
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
            val selectionArgs =
                arrayOf(
                    BACKUP_FILENAME,
                    "${Environment.DIRECTORY_DOCUMENTS}/",
                )
            contentResolver.delete(externalUri, selection, selectionArgs)

            // Insert new entry into the public Documents folder
            val values =
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_FILENAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS)
                }
            val insertedUri =
                contentResolver.insert(externalUri, values) ?: run {
                    Timber.e("MediaStore insert returned null URI")
                    return null
                }

            contentResolver.openOutputStream(insertedUri)?.use { os ->
                properties.store(
                    os,
                    "Settings backup for Aerial Views ${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR}.${BuildConfig.BUILD_TYPE})",
                )
            }

            val displayPath = "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_FILENAME"
            Timber.i("Settings exported via MediaStore to: $displayPath")
            displayPath
        } catch (e: Exception) {
            Timber.e(e, "Failed to export settings via MediaStore")
            null
        }
    }

    // Android 11 and below (API 30-): write via legacy File API to public Documents folder
    private fun exportViaLegacyFile(properties: Properties): String? {
        return try {
            val documentsFolder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            if (!documentsFolder.exists()) {
                documentsFolder.mkdirs()
            }

            if (!documentsFolder.canWrite()) {
                Timber.e("Documents folder not writable: ${documentsFolder.absolutePath}")
                return null
            }

            val outputFile = File(documentsFolder, BACKUP_FILENAME)
            if (outputFile.exists()) {
                outputFile.delete()
            }

            FileOutputStream(outputFile).use { fos ->
                properties.store(
                    fos,
                    "Settings backup for Aerial Views ${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR}.${BuildConfig.BUILD_TYPE})",
                )
            }

            Timber.i("Settings exported successfully to: ${outputFile.absolutePath}")
            outputFile.absolutePath
        } catch (e: Exception) {
            Timber.e(e, "Failed to export settings to Documents folder")
            null
        }
    }

    internal fun readBackup(
        context: Context,
        uri: Uri,
    ): List<BackupEntry>? =
        try {
            val text = context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_BACKUP_BYTES) }
            text?.let(::parseBackup)
        } catch (e: Exception) {
            Timber.e(e, "Failed to read settings backup")
            null
        }

    // Every key in a real backup carries a type prefix, so a key without one means the file is not
    // a backup and nothing from it is applied.
    internal fun parseBackup(text: String): List<BackupEntry>? {
        val properties = Properties().apply { load(StringReader(text)) }
        val entries =
            properties.map { (key, value) ->
                val keyString = key.toString()
                val type = PrefType.fromPrefix(keyString) ?: return null
                BackupEntry(keyString.substringAfter('_'), type, value.toString())
            }
        return entries.takeIf { it.isNotEmpty() }
    }

    internal fun InputStream.readUpTo(limit: Int): String? {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8 * 1024)
        while (true) {
            val read = read(chunk)
            if (read == -1) break
            buffer.write(chunk, 0, read)
            if (buffer.size() > limit) return null
        }
        // The export writes ISO-8859-1 with unicode escapes, so the same charset reads it back
        return String(buffer.toByteArray(), Charsets.ISO_8859_1)
    }

    internal fun applyBackup(
        context: Context,
        entries: List<BackupEntry>,
        clearExisting: Boolean = false,
    ): Boolean =
        try {
            val prefs = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)

            // SharedPreferences does not type check: a value imported under the wrong type
            // (for example float_weather_location_lat for a preference the app reads as a
            // String) makes every later read of that key throw a ClassCastException. Remember
            // the types already stored so an import cannot change them.
            val storedTypes = prefs.all.mapValues { [_, value] -> PrefType.fromValue(value) }

            prefs.edit {
                if (clearExisting) clear()

                entries.forEach { entry ->
                    val storedType = storedTypes[entry.key]
                    if (storedType != null && storedType != entry.type) {
                        Timber.w("Skipping ${entry.key}: value is stored as ${storedType.name.lowercase()}")
                        return@forEach
                    }

                    when (entry.type) {
                        PrefType.BOOLEAN -> {
                            putBoolean(entry.key, entry.value.toBoolean())
                        }

                        PrefType.FLOAT -> {
                            putFloat(entry.key, entry.value.toFloat())
                        }

                        PrefType.INT -> {
                            putInt(entry.key, entry.value.toInt())
                        }

                        PrefType.LONG -> {
                            putLong(entry.key, entry.value.toLong())
                        }

                        PrefType.STRING -> {
                            putString(entry.key, entry.value)
                        }

                        PrefType.STRING_SET -> {
                            val set =
                                if (entry.value.isEmpty()) {
                                    emptySet()
                                } else {
                                    entry.value.split("|||").toSet()
                                }
                            putStringSet(entry.key, set)
                        }
                    }
                }
            }
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to import settings")
            false
        }

    // A reset deletes the user's settings so every Kotpref falls back to its default. The
    // migration marker is kept, otherwise the next launch would replay every historical
    // migration against an empty file (and clear the image cache again).
    internal fun resetPreferences(context: Context): Boolean =
        try {
            val prefs = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
            val lastKnownVersion = prefs.getInt("last_known_version", 0)
            prefs.edit {
                clear()
                putInt("last_known_version", lastKnownVersion)
            }
            Timber.i("Settings reset to defaults")
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to reset settings")
            false
        }

    fun isExitToSettingSet(): Boolean {
        var isSetup = false
        GeneralPrefs.preferences.all.forEach {
            if (it.key.startsWith("button_") &&
                (it.key.endsWith("_press") || it.key.endsWith("_hold")) &&
                it.value.toStringOrEmpty().contains("EXIT_TO_SETTINGS")
            ) {
                isSetup = true
                return@forEach
            }
        }
        return isSetup
    }
}
