@file:Suppress("SameReturnValue")

package com.neilturner.aerialviews.ui.settings

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.databinding.DialogImportSettingsBinding
import com.neilturner.aerialviews.ui.controls.MenuStateFragment
import com.neilturner.aerialviews.ui.helpers.DialogHelper
import com.neilturner.aerialviews.ui.helpers.PermissionHelper
import com.neilturner.aerialviews.ui.helpers.PreferenceHelper
import com.neilturner.aerialviews.ui.helpers.restartApplication
import com.neilturner.aerialviews.utils.FirebaseHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ImportExportFragment :
    MenuStateFragment(),
    PreferenceManager.OnPreferenceTreeClickListener {
    private val requestWritePermission =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { isGranted: Boolean ->
            if (isGranted) {
                exportSettings()
            } else {
                DialogHelper.show(
                    requireContext(),
                    "",
                    requireContext().resources.getString(R.string.settings_export_failed),
                )
            }
        }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setPreferencesFromResource(R.xml.settings_import_export, rootKey)

        lifecycleScope.launch {
            processDataUri()
        }
    }

    override fun onResume() {
        super.onResume()
        FirebaseHelper.analyticsScreenView("ImportExport", this)
    }

    private suspend fun processDataUri() {
        val uri = dataUri() ?: return
        val ctx = context ?: return
        val entries = withContext(Dispatchers.IO) { PreferenceHelper.readBackup(ctx, uri) }
        if (entries == null) {
            DialogHelper.show(ctx, "", ctx.getString(R.string.settings_import_failed))
            return
        }
        importSettings(entries)
    }

    private fun dataUri(): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arguments?.getParcelable("dataUri", Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            arguments?.getParcelable("dataUri")
        }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        when {
            preference.key.contains("export_settings") -> {
                checkWritePermission()
                return true
            }

            preference.key.contains("reset_settings") -> {
                confirmResetSettings()
                return true
            }
        }
        return super.onPreferenceTreeClick(preference)
    }

    private fun confirmResetSettings() {
        val ctx = requireContext()
        DialogHelper.confirm(
            ctx,
            ctx.getString(R.string.settings_reset_confirm_title),
            ctx.getString(R.string.settings_reset_confirm_message),
            ctx.getString(R.string.button_reset),
        ) {
            if (PreferenceHelper.resetPreferences(ctx)) {
                showResetComplete(ctx)
            } else {
                DialogHelper.show(ctx, "", ctx.getString(R.string.settings_reset_failed))
            }
        }
    }

    private fun showResetComplete(ctx: Context) {
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.settings_reset_successful)
            .setMessage(R.string.settings_reset_restart_message)
            .setNegativeButton(R.string.button_later, null)
            .setPositiveButton(R.string.button_restart) { _, _ -> ctx.restartApplication() }
            .show()
    }

    private fun checkWritePermission() {
        val hasPermission = PermissionHelper.hasDocumentWritePermission(requireContext())
        if (!hasPermission) {
            requestWritePermission.launch(PermissionHelper.getWriteDocumentPermission())
        } else {
            exportSettings()
        }
    }

    private fun exportSettings() {
        val exportPath = PreferenceHelper.exportPreferences(requireContext())
        val res = requireContext().resources
        if (exportPath != null) {
            DialogHelper
                .show(
                    requireContext(),
                    "",
                    "${res.getString(R.string.settings_export_successful)}\n\n$exportPath",
                )
        } else {
            DialogHelper
                .show(
                    requireContext(),
                    "",
                    res.getString(R.string.settings_export_failed),
                )
        }
    }

    private fun importSettings(entries: List<PreferenceHelper.BackupEntry>) {
        val ctx = requireContext()
        val binding = DialogImportSettingsBinding.inflate(LayoutInflater.from(ctx))
        val res = ctx.resources

        AlertDialog
            .Builder(ctx)
            .setMessage(res.getString(R.string.settings_import_settings))
            .setView(binding.root)
            .setPositiveButton(res.getString(R.string.button_import)) { _, _ ->
                val clearExisting = binding.checkboxClearSettings.isChecked
                lifecycleScope.launch {
                    val current = context ?: return@launch
                    val success =
                        withContext(Dispatchers.IO) {
                            PreferenceHelper.applyBackup(current, entries, clearExisting)
                        }
                    val message =
                        if (success) {
                            R.string.settings_import_successful
                        } else {
                            R.string.settings_import_failed
                        }
                    DialogHelper.show(current, "", current.getString(message))
                }
            }.setNegativeButton(res.getString(R.string.button_cancel)) { dialog, _ ->
                dialog.dismiss()
            }.show()
    }
}
