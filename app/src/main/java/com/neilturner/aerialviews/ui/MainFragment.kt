package com.neilturner.aerialviews.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceManager
import com.neilturner.aerialviews.BuildConfig
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.models.prefs.LocalMediaPrefs
import com.neilturner.aerialviews.ui.controls.MenuStateFragment
import com.neilturner.aerialviews.ui.helpers.DeviceHelper
import com.neilturner.aerialviews.ui.helpers.PermissionHelper
import com.neilturner.aerialviews.ui.helpers.ToastHelper
import com.neilturner.aerialviews.utils.FirebaseHelper
import kotlinx.coroutines.launch
import timber.log.Timber

class MainFragment :
    MenuStateFragment(),
    PreferenceManager.OnPreferenceTreeClickListener {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setMenuLocale()
        setPreferencesFromResource(R.xml.main, rootKey)
        lifecycleScope.launch {
            updateAppNameWithVersion()
            resetLocalPermissionIfNeeded()
        }
        hideSystemOptionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        FirebaseHelper.analyticsScreenView("Main", this)
    }

    private fun hideSystemOptionsIfNeeded() {
        if (DeviceHelper.isFireTV()) {
            findPreference<Preference>("system_options")?.isVisible = false
        }
    }

    private fun updateAppNameWithVersion() {
        findPreference<PreferenceCategory>("app_name_category")
            ?.title = "${getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}"
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        if (preference.key.isNullOrEmpty()) {
            return super.onPreferenceTreeClick(preference)
        }

        if (preference.key.contains("system_options")) {
            openSystemScreensaverSettings()
            return true
        }

        if (preference.key.contains("preview_screensaver")) {
            testScreensaverSettings()
            return true
        }

        return super.onPreferenceTreeClick(preference)
    }

    private fun testScreensaverSettings() {
        val main = activity as MainActivity
        main.startScreensaver()
    }

    private fun setMenuLocale() {
        try {
            val appLocale =
                if (!GeneralPrefs.localeMenu.startsWith("default")) {
                    LocaleListCompat.forLanguageTags(GeneralPrefs.localeMenu)
                } else {
                    LocaleListCompat.getEmptyLocaleList()
                }
            AppCompatDelegate.setApplicationLocales(appLocale)
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    private fun resetLocalPermissionIfNeeded() {
        // Check if we still have permission on startup as they can be revoked outside the app.
        // Only require photo+video — audio is optional (music won't play without it).
        val canReadImagesVideos = PermissionHelper.hasVideoImagePermission(requireContext())
        if (LocalMediaPrefs.enabled &&
            !canReadImagesVideos
        ) {
            LocalMediaPrefs.enabled = false
        }
    }

    private fun openSystemScreensaverSettings() {
        // Show warning but try to invoke screensaver settings anyway
        // just in case device detection is wrong in future, etc
        val settingsRemoved = !DeviceHelper.canAccessScreensaverSettings(requireContext())
        if (settingsRemoved) {
            lifecycleScope.launch {
                ToastHelper.show(
                    requireContext(),
                    R.string.settings_system_options_removed,
                )
            }
        }

        val intents = mutableListOf<Intent>()
        intents +=
            Intent(
                Intent.ACTION_MAIN,
            ).setClassName("com.android.tv.settings", "com.android.tv.settings.device.display.daydream.DaydreamActivity")
        intents += Intent(SCREENSAVER_SETTINGS)
        // intents += Intent(SETTINGS)

        var launched = false
        for (intent in intents) {
            if (!intentAvailable(intent)) {
                continue
            }
            try {
                Timber.i("Trying... $intent")
                startActivity(intent)
                launched = true
                // Stop at the first one that opens so two settings screens don't stack
                break
            } catch (ex: Exception) {
                Timber.e(ex)
            }
        }

        // The "removed" message above already explains why nothing opened,
        // and if an intent did open there's nothing to report
        if (!launched && !settingsRemoved) {
            lifecycleScope.launch {
                ToastHelper.show(
                    requireContext(),
                    R.string.settings_system_options_error,
                )
            }
        }
    }

    private fun intentAvailable(intent: Intent): Boolean {
        val manager = requireActivity().packageManager
        val intents =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(
                        PackageManager.MATCH_DEFAULT_ONLY.toLong(),
                    ),
                )
            } else {
                manager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }

        if (intents.isEmpty()) {
            Timber.i("Intent not available... $intent")
        }
        return intents.isNotEmpty()
    }

    companion object {
        const val SETTINGS = "android.settings.SETTINGS"
        const val SCREENSAVER_SETTINGS = "android.settings.DREAM_SETTINGS"
    }
}
