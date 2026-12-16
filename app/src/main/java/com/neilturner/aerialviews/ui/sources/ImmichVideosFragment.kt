package com.neilturner.aerialviews.ui.sources

import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.data.network.UrlParser
import com.neilturner.aerialviews.models.enums.ImmichAuthType
import com.neilturner.aerialviews.models.prefs.ImmichMediaPrefs
import com.neilturner.aerialviews.providers.ProviderFetchResult
import com.neilturner.aerialviews.providers.immich.Album
import com.neilturner.aerialviews.providers.immich.ImmichMediaProvider
import com.neilturner.aerialviews.ui.controls.MenuStateFragment
import com.neilturner.aerialviews.ui.helpers.DialogHelper
import com.neilturner.aerialviews.ui.helpers.PermissionHelper
import com.neilturner.aerialviews.utils.FirebaseHelper
import com.neilturner.aerialviews.utils.setSummaryFromValues
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.launch
import timber.log.Timber

class ImmichVideosFragment :
    MenuStateFragment(),
    SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var requestLocalNetworkPermission: ActivityResultLauncher<String>
    private lateinit var urlPreference: EditTextPreference
    private lateinit var mediaSelectionPreference: MultiSelectListPreference
    private lateinit var authTypePreference: ListPreference
    private lateinit var validateSslPreference: Preference
    private lateinit var passwordPreference: EditTextPreference
    private lateinit var apiKeyPreference: EditTextPreference
    private lateinit var selectAlbumsPreference: Preference
    private lateinit var pathnamePreference: EditTextPreference
    private lateinit var includeFavoritesPreference: Preference
    private lateinit var includeRatedPreference: Preference
    private lateinit var includeLimitPreference: Preference
    private lateinit var includeRecentPreference: Preference

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        requestLocalNetworkPermission =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

        setPreferencesFromResource(R.xml.sources_immich_videos, rootKey)
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)

        checkForLocalNetworkPermission()

        urlPreference = findPreference("immich_media_url")!!
        mediaSelectionPreference = findPreference("immich_media_selection")!!
        authTypePreference = findPreference("immich_media_auth_type")!!
        validateSslPreference = findPreference("immich_media_validate_ssl")!!
        passwordPreference = findPreference("immich_media_password")!!
        apiKeyPreference = findPreference("immich_media_api_key")!!
        selectAlbumsPreference = findPreference("immich_media_selected_album_ids")!!
        pathnamePreference = findPreference("immich_media_pathname")!!
        includeFavoritesPreference = findPreference("immich_media_include_favorites")!!
        includeRatedPreference = findPreference("immich_media_include_ratings")!!
        includeLimitPreference = findPreference("immich_media_include_random")!!
        includeRecentPreference = findPreference("immich_media_include_recent")!!

        lifecycleScope.launch {
            updateAuthTypeVisibility()
            updateSummary()
            setupPreferenceClickListeners()
        }
    }

    override fun onResume() {
        super.onResume()
        FirebaseHelper.analyticsScreenView("Immich", this)
    }

    override fun onDestroy() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
        super.onDestroy()
    }

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences,
        key: String?,
    ) {
        if (key == "immich_media_auth_type") {
            updateAuthTypeVisibility()
        }

        updateSummary()
    }

    private fun checkForLocalNetworkPermission() {
        if (PermissionHelper.hasLocalNetworkPermission(requireContext())) {
            return
        }
        requestLocalNetworkPermission.launch(PermissionHelper.getLocalNetworkPermission())
    }

    private fun setupPreferenceClickListeners() {
        urlPreference.setOnPreferenceChangeListener { _, newValue ->
            try {
                UrlParser.parseServerUrl(newValue.toString())
                clearSelectedAlbumsIfChanged(urlPreference.text.orEmpty(), newValue.toString())
                true
            } catch (e: IllegalArgumentException) {
                AlertDialog
                    .Builder(requireContext())
                    .setMessage(getString(R.string.immich_media_url_invalid))
                    .setPositiveButton(R.string.button_ok, null)
                    .show()
                false
            }
        }

        apiKeyPreference.setOnPreferenceChangeListener { _, newValue ->
            clearSelectedAlbumsIfChanged(apiKeyPreference.text.orEmpty(), newValue.toString())
            true
        }

        val networkExceptionHandler =
            CoroutineExceptionHandler { _, exception ->
                Timber.e(exception, "Unhandled network error")
            }

        findPreference<Preference>("immich_media_test_connection")?.setOnPreferenceClickListener {
            lifecycleScope.launch(networkExceptionHandler) { testImmichConnection() }
            true
        }

        selectAlbumsPreference.setOnPreferenceClickListener {
            lifecycleScope.launch(networkExceptionHandler) { pickAlbums() }
            true
        }
    }

    private fun clearSelectedAlbumsIfChanged(
        currentValue: String,
        newValue: String,
    ) {
        if (currentValue != newValue && ImmichMediaPrefs.selectedAlbumIds.isNotEmpty()) {
            ImmichMediaPrefs.selectedAlbumIds.clear()
        }
    }

    private fun updateSummary() {
        mediaSelectionPreference.setSummaryFromValues(ImmichMediaPrefs.mediaSelection)

        // Server URL
        val url = urlPreference.text
        if (!url.isNullOrEmpty()) {
            if (url.endsWith("/")) {
                val newUrl = url.dropLast(1)
                urlPreference.text = newUrl
                urlPreference.summary = newUrl
            } else {
                urlPreference.summary = url
            }
        } else {
            urlPreference.summary = getString(R.string.immich_media_url_summary)
        }

        // Shared Link Password
        passwordPreference.summary =
            if (passwordPreference.text.isNullOrEmpty()) {
                getString(R.string.immich_media_password_summary)
            } else {
                "*".repeat(passwordPreference.text!!.length)
            }

        // API Key
        apiKeyPreference.summary =
            if (apiKeyPreference.text.isNullOrEmpty()) {
                getString(R.string.immich_media_api_key_summary)
            } else {
                "*".repeat(apiKeyPreference.text!!.length)
            }

        // Selected Albums
        selectAlbumsPreference.summary =
            if (ImmichMediaPrefs.selectedAlbumIds.isEmpty()) {
                getString(R.string.immich_media_select_albums_summary)
            } else {
                getString(
                    R.string.immich_media_selected_albums,
                    ImmichMediaPrefs.selectedAlbumIds.size,
                )
            }

        // Include Ratings
        includeRatedPreference.summary =
            if (ImmichMediaPrefs.includeRatings.isEmpty()) {
                "No rated photos selected"
            } else {
                val selectedRatings = ImmichMediaPrefs.includeRatings.sorted().joinToString(", ") { "$it★" }
                "$selectedRatings photos selected"
            }
    }

    private fun updateAuthTypeVisibility() {
        val authType = ImmichAuthType.valueOf(authTypePreference.value)
        when (authType) {
            ImmichAuthType.SHARED_LINK -> {
                pathnamePreference.isVisible = true
                passwordPreference.isVisible = true
                apiKeyPreference.isVisible = false
                selectAlbumsPreference.isVisible = false
                includeFavoritesPreference.isVisible = false
                includeRatedPreference.isVisible = false
                includeLimitPreference.isVisible = false
                includeRecentPreference.isVisible = false
            }

            ImmichAuthType.API_KEY -> {
                pathnamePreference.isVisible = false
                passwordPreference.isVisible = false
                apiKeyPreference.isVisible = true
                selectAlbumsPreference.isVisible = true
                includeFavoritesPreference.isVisible = true
                includeRatedPreference.isVisible = true
                includeLimitPreference.isVisible = true
                includeRecentPreference.isVisible = true
            }
        }
    }

    private suspend fun testImmichConnection() {
        val context = context ?: return
        val progressDialog =
            DialogHelper.progressDialog(
                context,
                context.getString(R.string.message_media_searching),
            )
        progressDialog.show()

        val provider = ImmichMediaProvider(context, ImmichMediaPrefs)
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

        DialogHelper.showOnMain(context, context.getString(R.string.immich_media_test_results), message)
    }

    private suspend fun pickAlbums() {
        val context = context ?: return
        val progressDialog =
            DialogHelper.progressDialog(
                context,
                context.getString(R.string.message_media_searching),
            )
        progressDialog.show()

        if (ImmichMediaPrefs.url.isNotEmpty() && ImmichMediaPrefs.apiKey.isNotEmpty()) {
            val provider = ImmichMediaProvider(context, ImmichMediaPrefs)
            try {
                provider.fetchAlbums().fold(
                    onSuccess = { albums ->
                        progressDialog.dismiss()
                        if (isAdded) {
                            showAlbumMultiSelectDialog(albums)
                        }
                    },
                    onFailure = { exception ->
                        Timber.e(exception, "Failed to load albums for selection")
                        progressDialog.dismiss()
                        if (isAdded) {
                            DialogHelper.show(
                                context,
                                "Error",
                                "Failed to load albums: ${exception.message}",
                            )
                        }
                    },
                )
            } catch (e: Exception) {
                Timber.e(e, "Exception while fetching albums")
                progressDialog.dismiss()
                if (isAdded) {
                    DialogHelper.show(
                        context,
                        "Error",
                        "Failed to load albums: ${e.message}",
                    )
                }
            }
        } else {
            progressDialog.dismiss()
            if (isAdded) {
                DialogHelper.show(
                    context,
                    "Configuration Required",
                    "Please configure server URL and API key first.",
                )
            }
        }
    }

    private fun showAlbumMultiSelectDialog(albums: List<Album>) {
        if (albums.isEmpty()) {
            DialogHelper.show(
                requireContext(),
                "No Albums",
                "No albums found in your Immich instance.",
            )
            return
        }

        val albumNames = albums.map { "${it.name} (${it.assetCount} assets)" }.toTypedArray()
        val albumIds = albums.map { it.id }.toTypedArray()
        val availableAlbumIds = albumIds.toSet()
        val currentSelectedAlbumIds = ImmichMediaPrefs.selectedAlbumIds.intersect(availableAlbumIds)
        val tempSelectedAlbumIds = currentSelectedAlbumIds.toMutableSet()
        val checkedItems =
            BooleanArray(albums.size) { index ->
                currentSelectedAlbumIds.contains(albumIds[index])
            }

        AlertDialog
            .Builder(requireContext())
            .setTitle("Select Albums")
            .setMultiChoiceItems(albumNames, checkedItems) { _, which, isChecked ->
                if (isChecked) {
                    tempSelectedAlbumIds.add(albumIds[which])
                } else {
                    tempSelectedAlbumIds.remove(albumIds[which])
                }
            }.setPositiveButton("OK") { _, _ ->
                ImmichMediaPrefs.selectedAlbumIds.clear()
                ImmichMediaPrefs.selectedAlbumIds.addAll(tempSelectedAlbumIds)
                updateSummary()
            }.setNegativeButton("Cancel", null)
            .create()
            .show()
    }
}
