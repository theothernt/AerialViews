package com.neilturner.aerialviews.ui.settings

import android.os.Bundle
import android.text.InputType
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.data.screensaver.FailureReason
import com.neilturner.aerialviews.data.screensaver.RejectionReason
import com.neilturner.aerialviews.data.screensaver.ScreensaverServices
import com.neilturner.aerialviews.data.screensaver.ScreensaverSettingsManager
import com.neilturner.aerialviews.data.screensaver.ScreensaverStatus
import com.neilturner.aerialviews.data.screensaver.ScreensaverUpdateResult
import com.neilturner.aerialviews.data.screensaver.adb.AdbAccessResult
import com.neilturner.aerialviews.data.screensaver.adb.ApprovalReason
import com.neilturner.aerialviews.data.screensaver.adb.UnavailableReason
import com.neilturner.aerialviews.data.screensaver.adb.isAdbPortOpen
import com.neilturner.aerialviews.ui.controls.MenuStateFragment
import com.neilturner.aerialviews.ui.helpers.DialogHelper
import com.neilturner.aerialviews.ui.helpers.ToastHelper
import com.neilturner.aerialviews.utils.FirebaseHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

class DefaultScreensaverFragment : MenuStateFragment() {
    private var state: DefaultScreensaverUiState = DefaultScreensaverUiState.Idle
    private var status: ScreensaverStatus? = null
    private var job: Job? = null
    private var progressDialog: AlertDialog? = null

    private val manager: ScreensaverSettingsManager
        get() = ScreensaverServices.get(requireContext()).settingsManager

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        setPreferencesFromResource(R.xml.settings_default_screensaver, rootKey)

        findPreference<Preference>(KEY_AUTHORISE)?.setOnPreferenceClickListener {
            perform(null)
            true
        }

        findPreference<Preference>(KEY_SET)?.setOnPreferenceClickListener {
            perform { manager.setAsDefault() }
            true
        }

        findPreference<Preference>(KEY_RESTORE)?.setOnPreferenceClickListener {
            confirmRestore()
            true
        }

        findPreference<EditTextPreference>(KEY_TIMEOUT_SET)?.setOnPreferenceChangeListener { _, newValue ->
            val minutes = (newValue as? String)?.trim()?.toIntOrNull()
            if (minutes == null || minutes !in MIN_TIMEOUT_MINUTES..MAX_TIMEOUT_MINUTES) {
                showMessage(getString(R.string.default_screensaver_result_invalid_timeout))
                return@setOnPreferenceChangeListener false
            }

            applyTimeout(minutes * MILLIS_PER_MINUTE)
            true
        }
    }

    override fun onResume() {
        super.onResume()
        FirebaseHelper.analyticsScreenView("DefaultScreensaver", this)
        bindTimeoutKeypad()
        refresh()
    }

    /**
     * EditTextPreference ignores `android:inputType`, and the base class installs its own bind
     * listener on every resume, so the keypad has to be requested again after [super.onResume].
     */
    private fun bindTimeoutKeypad() {
        findPreference<EditTextPreference>(KEY_TIMEOUT_SET)?.setOnBindEditTextListener { editText ->
            editText.inputType = InputType.TYPE_CLASS_NUMBER
        }
    }

    override fun onDestroyView() {
        job?.cancel()
        job = null
        progressDialog?.dismiss()
        progressDialog = null
        super.onDestroyView()
    }

    /** Only settings and package manager reads, so it is safe to run on every resume. */
    private fun refresh() {
        val current = manager.status()
        status = current
        render(current)
    }

    private fun render(status: ScreensaverStatus) {
        findPreference<Preference>(KEY_STATUS)?.summary =
            when {
                !status.isServiceAvailable -> {
                    getString(R.string.default_screensaver_status_unavailable)
                }

                status.isDefault && status.isScreensaverEnabled -> {
                    getString(R.string.default_screensaver_status_default)
                }

                status.isDefault -> {
                    getString(R.string.default_screensaver_status_disabled)
                }

                else -> {
                    getString(R.string.default_screensaver_status_not_default)
                }
            }

        findPreference<Preference>(KEY_AUTHORISE)?.isVisible = status.showAuthorise
        findPreference<Preference>(KEY_SET)?.isVisible = status.showSetAsDefault
        findPreference<Preference>(KEY_RESTORE)?.isVisible = status.showRestore

        findPreference<Preference>(KEY_TIMEOUT_CURRENT)?.summary =
            status.timeoutMillis?.let { formatTimeout(it) }
                ?: getString(R.string.default_screensaver_timeout_unset)

        findPreference<EditTextPreference>(KEY_TIMEOUT_SET)?.isEnabled = status.canChangeTimeout
        findPreference<EditTextPreference>(KEY_TIMEOUT_SET)?.text =
            status.timeoutMillis
                ?.takeIf { it != NEVER_TIMEOUT_MILLIS && it % MILLIS_PER_MINUTE == 0 }
                ?.let { (it / MILLIS_PER_MINUTE).toString() }
                .orEmpty()

        ensureFocus()
    }

    private fun formatTimeout(millis: Int): String {
        if (millis == NEVER_TIMEOUT_MILLIS) {
            return getString(R.string.default_screensaver_timeout_never)
        }

        val minutes = millis / MILLIS_PER_MINUTE
        return if (millis % MILLIS_PER_MINUTE == 0) {
            resources.getQuantityString(
                R.plurals.default_screensaver_timeout_minutes,
                minutes,
                minutes,
            )
        } else {
            getString(R.string.default_screensaver_timeout_seconds, millis / 1000)
        }
    }

    /**
     * Rows are hidden rather than disabled, so the row that had focus can disappear under it. The
     * second pass catches the focus the base class restores from a remembered position, which may
     * now be a hidden row.
     */
    private fun ensureFocus() {
        val list = listView ?: return
        list.post { focusFirstSelectableIfStranded() }
        list.postDelayed({ focusFirstSelectableIfStranded() }, FOCUS_RECHECK_MILLIS)
    }

    private fun focusFirstSelectableIfStranded() {
        val list = listView ?: return
        val focused = list.findFocus()
        if (focused != null && focused !== list) return

        for (index in 0 until list.childCount) {
            val child = list.getChildAt(index)
            if (child.isFocusable && child.visibility == View.VISIBLE) {
                child.requestFocus()
                return
            }
        }
    }

    /**
     * Runs [queued], authorising first when the app cannot write the settings directly.
     *
     * A null [queued] means "authorise only", which is what the Authorise row asks for.
     */
    private fun perform(queued: (suspend () -> ScreensaverUpdateResult)?) {
        if (state != DefaultScreensaverUiState.Idle) return

        if (status?.canWriteDirectly == true) {
            launchApplying(queued)
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            // Checked before the flow starts rather than after a failed handshake, so a device
            // with nothing listening on the ADB port is told so immediately instead of being left
            // behind a progress dialog.
            if (!isAdbPortOpen()) {
                showMessage(getString(R.string.default_screensaver_adb_no_listener))
                return@launch
            }

            // The system approval prompt must never appear without this, because it asks for
            // access to the whole device and looks like it belongs to something else.
            DialogHelper.confirm(
                requireContext(),
                getString(R.string.default_screensaver_authorise_dialog_title),
                getString(R.string.default_screensaver_authorise_dialog_message),
                getString(R.string.default_screensaver_authorise_dialog_positive),
            ) { launchAuthorising(queued) }
        }
    }

    private fun launchAuthorising(queued: (suspend () -> ScreensaverUpdateResult)?) {
        job =
            viewLifecycleOwner.lifecycleScope.launch {
                runHandlingTimeout {
                    setState(
                        DefaultScreensaverUiState.Authorising,
                        R.string.default_screensaver_progress_authorising,
                    )

                    val access = manager.authorise()
                    if (access is AdbAccessResult.Granted) {
                        applyChanges(queued)
                    } else {
                        setState(DefaultScreensaverUiState.Idle)
                        showMessage(adbMessage(access))
                    }
                }
            }
    }

    private fun launchApplying(queued: (suspend () -> ScreensaverUpdateResult)?) {
        job =
            viewLifecycleOwner.lifecycleScope.launch {
                runHandlingTimeout { applyChanges(queued) }
            }
    }

    /**
     * Runs [block], turning an expired ADB deadline into a closed dialog and a message.
     *
     * A timeout is a cancellation, which `launch` drops without running the rest of the flow. That
     * would leave the progress dialog on screen with no work behind it. The rows are refreshed
     * because a write may have applied only part of its change. Other cancellations, such as the
     * screen closing, must still unwind.
     */
    private suspend fun runHandlingTimeout(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: TimeoutCancellationException) {
            if (!isAdded || view == null) return
            setState(DefaultScreensaverUiState.Idle)
            refresh()
            showMessage(getString(R.string.default_screensaver_adb_timeout))
        }
    }

    private suspend fun applyChanges(queued: (suspend () -> ScreensaverUpdateResult)?) {
        if (queued == null) {
            setState(DefaultScreensaverUiState.Idle)
            refresh()
            return
        }

        setState(DefaultScreensaverUiState.Applying, R.string.default_screensaver_progress_applying)
        val result = queued()
        setState(DefaultScreensaverUiState.Idle)
        showResult(result)
        refresh()
    }

    private fun setState(
        newState: DefaultScreensaverUiState,
        messageRes: Int? = null,
    ) {
        state = newState

        if (newState == DefaultScreensaverUiState.Idle) {
            progressDialog?.dismiss()
            progressDialog = null
            return
        }

        val message = getString(messageRes ?: R.string.default_screensaver_progress_applying)
        val existing = progressDialog
        if (existing == null) {
            progressDialog =
                DialogHelper.progressDialog(requireContext(), message).also { it.show() }
        } else {
            DialogHelper.updateProgressMessage(existing, message)
        }
    }

    private fun confirmRestore() {
        if (state != DefaultScreensaverUiState.Idle) return

        var message = getString(R.string.default_screensaver_restore_dialog_message)
        if (status?.isSnapshotStale == true) {
            message += "\n\n" + getString(R.string.default_screensaver_restore_dialog_stale)
        }

        DialogHelper.confirm(
            requireContext(),
            getString(R.string.default_screensaver_restore_dialog_title),
            message,
            getString(R.string.default_screensaver_restore_title),
        ) { perform { manager.restore() } }
    }

    private fun applyTimeout(millis: Int) {
        if (state != DefaultScreensaverUiState.Idle) return

        job =
            viewLifecycleOwner.lifecycleScope.launch {
                runHandlingTimeout {
                    showResult(manager.setTimeout(millis))
                    refresh()
                }
            }
    }

    private suspend fun showResult(result: ScreensaverUpdateResult) {
        when (result) {
            ScreensaverUpdateResult.Applied -> {
                ToastHelper.show(requireContext(), R.string.default_screensaver_result_applied)
            }

            ScreensaverUpdateResult.Unchanged -> {
                ToastHelper.show(requireContext(), R.string.default_screensaver_result_unchanged)
            }

            is ScreensaverUpdateResult.Rejected -> {
                showMessage(rejectionMessage(result.reason))
            }

            is ScreensaverUpdateResult.AdbUnavailable -> {
                showMessage(adbMessage(result.access))
            }

            is ScreensaverUpdateResult.Failed -> {
                showMessage(failureMessage(result.reason))
            }
        }
    }

    private fun showMessage(message: String) {
        DialogHelper.show(
            requireContext(),
            getString(R.string.default_screensaver_error_title),
            message,
        )
    }

    private fun rejectionMessage(reason: RejectionReason): String =
        when (reason) {
            RejectionReason.INVALID_COMPONENT -> {
                getString(R.string.default_screensaver_result_invalid_component)
            }

            RejectionReason.NOT_INSTALLED -> {
                getString(R.string.default_screensaver_result_not_installed)
            }

            RejectionReason.INVALID_TIMEOUT -> {
                getString(R.string.default_screensaver_result_invalid_timeout)
            }

            RejectionReason.NO_SNAPSHOT -> {
                getString(R.string.default_screensaver_result_no_snapshot)
            }

            RejectionReason.SNAPSHOT_UNINSTALLED -> {
                getString(R.string.default_screensaver_result_snapshot_uninstalled)
            }
        }

    private fun failureMessage(reason: FailureReason): String =
        when (reason) {
            FailureReason.WRITE_REJECTED -> {
                getString(R.string.default_screensaver_result_write_rejected)
            }

            FailureReason.PERMISSION_DENIED -> {
                getString(R.string.default_screensaver_result_permission_denied)
            }

            FailureReason.TRANSPORT_ERROR -> {
                getString(R.string.default_screensaver_result_transport_error)
            }
        }

    private fun adbMessage(access: AdbAccessResult): String =
        when (access) {
            AdbAccessResult.Granted -> {
                getString(R.string.default_screensaver_result_applied)
            }

            is AdbAccessResult.NeedsApproval -> {
                when (access.reason) {
                    ApprovalReason.PAIRING_REQUIRED -> {
                        getString(R.string.default_screensaver_adb_pairing_required)
                    }

                    ApprovalReason.PROMPT_PENDING -> {
                        getString(R.string.default_screensaver_adb_prompt_pending)
                    }

                    ApprovalReason.KEY_REJECTED -> {
                        getString(R.string.default_screensaver_adb_key_rejected)
                    }
                }
            }

            is AdbAccessResult.Unavailable -> {
                when (access.reason) {
                    UnavailableReason.NO_LISTENER -> {
                        getString(R.string.default_screensaver_adb_no_listener)
                    }

                    UnavailableReason.SHELL_UNUSABLE -> {
                        getString(R.string.default_screensaver_adb_shell_unusable)
                    }

                    UnavailableReason.UNKNOWN -> {
                        getString(R.string.default_screensaver_adb_unknown)
                    }
                }
            }
        }

    private companion object {
        const val KEY_STATUS = "default_screensaver_status"
        const val KEY_AUTHORISE = "default_screensaver_authorise"
        const val KEY_SET = "default_screensaver_set"
        const val KEY_RESTORE = "default_screensaver_restore"
        const val KEY_TIMEOUT_CURRENT = "default_screensaver_timeout_current"
        const val KEY_TIMEOUT_SET = "default_screensaver_timeout_set"

        const val MILLIS_PER_MINUTE = 60_000

        const val MIN_TIMEOUT_MINUTES = 1

        /** The largest whole-minute value that still fits `screen_off_timeout` as an `Int`. */
        const val MAX_TIMEOUT_MINUTES = Int.MAX_VALUE / MILLIS_PER_MINUTE

        /** What Android TV writes to `screen_off_timeout` for "Sleep: Never". */
        const val NEVER_TIMEOUT_MILLIS = Int.MAX_VALUE

        /** Long enough for the base class to have restored its remembered focus first. */
        const val FOCUS_RECHECK_MILLIS = 150L
    }
}
