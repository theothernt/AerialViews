@file:Suppress("SameReturnValue")

package com.neilturner.aerialviews.ui.settings

import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreference
import com.neilturner.aerialviews.BuildConfig
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.models.prefs.UpdatePrefs
import com.neilturner.aerialviews.ui.controls.MenuStateFragment
import com.neilturner.aerialviews.ui.helpers.UpdatePrompt
import com.neilturner.aerialviews.updates.UpdateController
import com.neilturner.aerialviews.updates.UpdateFeature
import com.neilturner.aerialviews.utils.FirebaseHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AboutFragment : MenuStateFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setPreferencesFromResource(R.xml.settings_about, rootKey)
        setupUpdates()
    }

    override fun onResume() {
        super.onResume()
        FirebaseHelper.analyticsScreenView("About", this)
        updateSummary()
        updateUpdateSummary()
    }

    private fun setupUpdates() {
        val category = findPreference<PreferenceCategory>("about_auto_update")
        val autoCheck = findPreference<SwitchPreference>("about_update_auto_check")
        val checkForUpdates = findPreference<Preference>("about_check_for_updates")
        val preReleases = findPreference<SwitchPreference>("about_update_prereleases")

        category?.isVisible = UpdateFeature.ENABLED
        autoCheck?.isVisible = UpdateFeature.ENABLED
        checkForUpdates?.isVisible = UpdateFeature.ENABLED
        preReleases?.isVisible = UpdateFeature.ENABLED
        if (!UpdateFeature.ENABLED) return

        autoCheck?.isChecked = UpdatePrefs.autoCheckEnabled
        autoCheck?.setOnPreferenceChangeListener { _, newValue ->
            UpdatePrefs.autoCheckEnabled = newValue as Boolean
            true
        }

        preReleases?.isChecked = UpdatePrefs.allowPreReleases
        preReleases?.setOnPreferenceChangeListener { _, newValue ->
            UpdatePrefs.allowPreReleases = newValue as Boolean
            true
        }

        checkForUpdates?.setOnPreferenceClickListener {
            lifecycleScope.launch {
                UpdatePrompt.check(requireContext(), manual = true)
            }
            true
        }
    }

    private fun updateSummary() {
        val version = findPreference<Preference>("about_version")
        val date = findPreference<Preference>("about_date")

        version?.summary = buildVersionSummary()
        date?.summary = buildDateSummary()
    }

    private fun updateUpdateSummary() {
        if (!UpdateFeature.ENABLED) return

        val checkForUpdates = findPreference<Preference>("about_check_for_updates") ?: return

        val pending = UpdateController.pendingCandidate()
        checkForUpdates.summary =
            when {
                pending != null -> getString(R.string.update_summary_available, pending.versionName)
                UpdatePrefs.lastCheckedAt > 0 -> getString(R.string.update_summary_last_checked, formatDate(UpdatePrefs.lastCheckedAt))
                else -> getString(R.string.about_check_for_updates_summary)
            }
    }

    private fun buildVersionSummary(): String = "Aerial Views ${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR}.${BuildConfig.BUILD_TYPE})"

    private fun buildDateSummary(): String = formatDate(BuildConfig.BUILD_TIME.toLong())

    private fun formatDate(timestamp: Long): String {
        val dateFormat = SimpleDateFormat("dd/MM/yyyy 'at' HH:mm", Locale.getDefault())
        return dateFormat.format(Date(timestamp))
    }
}
