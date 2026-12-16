package com.neilturner.aerialviews.ui.sources

import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.preference.CheckBoxPreference
import androidx.preference.EditTextPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.data.network.SambaHelper
import com.neilturner.aerialviews.models.prefs.SambaMediaPrefs
import com.neilturner.aerialviews.providers.ProviderFetchResult
import com.neilturner.aerialviews.providers.samba.SambaMediaProvider
import com.neilturner.aerialviews.ui.controls.MenuStateFragment
import com.neilturner.aerialviews.ui.helpers.DialogHelper
import com.neilturner.aerialviews.ui.helpers.PermissionHelper
import com.neilturner.aerialviews.utils.FirebaseHelper
import com.neilturner.aerialviews.utils.setSummaryFromValues
import com.neilturner.aerialviews.utils.toStringOrEmpty
import kotlinx.coroutines.launch

class SambaVideosFragment :
    MenuStateFragment(),
    SharedPreferences.OnSharedPreferenceChangeListener,
    PreferenceManager.OnPreferenceTreeClickListener {
    private lateinit var requestLocalNetworkPermission: ActivityResultLauncher<String>

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        requestLocalNetworkPermission =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

        setPreferencesFromResource(R.xml.sources_samba_videos, rootKey)
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)

        checkForLocalNetworkPermission()
        updateSummary()
    }

    override fun onResume() {
        super.onResume()
        FirebaseHelper.analyticsScreenView("Samba", this)
    }

    override fun onDestroy() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
        super.onDestroy()
    }

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences,
        key: String?,
    ) {
        updateSummary()
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        if (preference.key.isNullOrEmpty()) {
            return super.onPreferenceTreeClick(preference)
        }

        if (preference.key.contains("samba_videos_test_connection")) {
            lifecycleScope.launch { testSambaConnection() }
            return true
        }

        return super.onPreferenceTreeClick(preference)
    }

    private fun checkForLocalNetworkPermission() {
        if (PermissionHelper.hasLocalNetworkPermission(requireContext())) {
            return
        }
        requestLocalNetworkPermission.launch(PermissionHelper.getLocalNetworkPermission())
    }

    private fun updateSummary() {
        val mediaSelection = findPreference<MultiSelectListPreference>("samba_media_selection")
        mediaSelection?.setSummaryFromValues(SambaMediaPrefs.mediaSelection)

        val dialects = findPreference<MultiSelectListPreference>("samba_videos_smb_dialects")
        dialects?.setSummaryFromValues(dialects.values)

        // Host name
        val hostname = findPreference<EditTextPreference>("samba_videos_hostname")
        if (hostname?.text.toStringOrEmpty().isNotEmpty()) {
            hostname?.summary = hostname.text
        } else {
            hostname?.summary = getString(R.string.samba_videos_hostname_summary)
        }

        // Domain name
        val domainname = findPreference<EditTextPreference>("samba_videos_domainname")
        if (domainname?.text.toStringOrEmpty().isNotEmpty()) {
            domainname?.summary = domainname.text
        } else {
            domainname?.summary = getString(R.string.samba_videos_domainname_summary)
        }

        // Share name
        val sharename = findPreference<EditTextPreference>("samba_videos_sharename")
        if (sharename?.text.toStringOrEmpty().isNotEmpty()) {
            val fixedShareName = SambaHelper.fixShareName(SambaMediaPrefs.shareName)
            SambaMediaPrefs.shareName = fixedShareName
            sharename?.summary = fixedShareName
            sharename?.text = fixedShareName
        } else {
            sharename?.summary = getString(R.string.samba_videos_sharename_summary)
        }

        // Username
        val username = findPreference<EditTextPreference>("samba_videos_username")
        if (username?.text.toStringOrEmpty().isNotEmpty()) {
            username?.summary = username.text
        } else {
            username?.summary = getString(R.string.samba_videos_username_summary)
        }

        // Password
        val password = findPreference<EditTextPreference>("samba_videos_password")
        if (password?.text.toStringOrEmpty().isNotEmpty()) {
            password?.summary = "*".repeat(SambaMediaPrefs.password.length)
        } else {
            password?.summary = getString(R.string.samba_videos_password_summary)
        }

        // Subfolders
        val subfolders = findPreference<CheckBoxPreference>("samba_videos_search_subfolders")
        subfolders?.isChecked = SambaMediaPrefs.searchSubfolders

        // Encryption
        val encryption = findPreference<CheckBoxPreference>("samba_videos_enable_encryption")
        encryption?.isChecked = SambaMediaPrefs.enableEncryption

        // Exclude filename terms
        val excludeTerms = findPreference<EditTextPreference>("samba_videos_exclude_filename_terms")
        excludeTerms?.summary =
            excludeTerms.text.toStringOrEmpty().ifEmpty { getString(R.string.exclude_filename_terms_summary) }
    }

    private suspend fun testSambaConnection() {
        val context = context ?: return
        val progressDialog =
            DialogHelper.progressDialog(
                context,
                context.getString(R.string.message_media_searching),
            )
        progressDialog.show()

        val provider = SambaMediaProvider(context, SambaMediaPrefs)
        val message =
            try {
                when (val result = provider.fetch()) {
                    is ProviderFetchResult.Success -> result.summary
                    is ProviderFetchResult.Error -> result.message
                }
            } finally {
                progressDialog.dismiss()
            }

        if (!isAdded) return

        DialogHelper.showOnMain(
            context,
            context.getString(R.string.samba_videos_test_results),
            message,
        )
    }
}
