package com.neilturner.aerialviews.ui.helpers

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.neilturner.aerialviews.BuildConfig
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.updates.ApkInstaller
import com.neilturner.aerialviews.updates.UpdateCandidate
import com.neilturner.aerialviews.updates.UpdateCheckOutcome
import com.neilturner.aerialviews.updates.UpdateController
import com.neilturner.aerialviews.updates.UpdateFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

object UpdatePrompt {
    private val prompted = AtomicBoolean(false)

    /**
     * Automatic checks notify at most once per process, and only while the settings UI is open -
     * a screensaver must never be interrupted. Only a manual check offers the download dialog.
     */
    suspend fun check(
        context: Context,
        manual: Boolean,
    ) {
        if (!UpdateFeature.ENABLED) return
        if (!manual && !prompted.compareAndSet(false, true)) return

        if (manual) {
            ToastHelper.show(context, R.string.update_checking)
        }

        val outcome = if (manual) UpdateController.checkNow(context) else UpdateController.checkIfDue(context)

        when (outcome) {
            is UpdateCheckOutcome.Available -> {
                if (manual) {
                    offer(context, outcome.candidate)
                } else {
                    ToastHelper.show(
                        context,
                        context.getString(R.string.update_available_toast, outcome.candidate.versionName),
                    )
                }
            }

            is UpdateCheckOutcome.UpToDate, is UpdateCheckOutcome.Snoozed -> {
                if (manual) ToastHelper.show(context, R.string.update_up_to_date)
            }

            is UpdateCheckOutcome.Skipped -> {
                if (manual) ToastHelper.show(context, R.string.update_check_throttled)
            }

            is UpdateCheckOutcome.Offline -> {
                if (manual) ToastHelper.show(context, R.string.update_offline)
            }

            is UpdateCheckOutcome.Unavailable -> {
                if (manual) {
                    DialogHelper.showOnMain(
                        context,
                        context.getString(R.string.update_check_failed_title),
                        context.getString(R.string.update_check_failed_message),
                    )
                }
            }
        }
    }

    private suspend fun offer(
        context: Context,
        candidate: UpdateCandidate,
    ) {
        val confirmed = withContext(Dispatchers.Main) { confirm(context, candidate.versionName) }
        if (!confirmed) {
            UpdateController.snooze(candidate.versionName)
            return
        }
        downloadAndInstall(context, candidate)
    }

    private suspend fun confirm(
        context: Context,
        versionName: String,
    ): Boolean =
        suspendCancellableCoroutine { continuation ->
            val dialog =
                AlertDialog
                    .Builder(context)
                    .setTitle(R.string.update_available_title)
                    .setMessage(
                        context.getString(R.string.update_available_message, versionName, BuildConfig.VERSION_NAME),
                    ).setNegativeButton(R.string.update_remind_later) { _, _ ->
                        if (continuation.isActive) continuation.resume(false)
                    }.setPositiveButton(R.string.button_download) { _, _ ->
                        if (continuation.isActive) continuation.resume(true)
                    }.setOnCancelListener {
                        if (continuation.isActive) continuation.resume(false)
                    }.create()

            continuation.invokeOnCancellation { dialog.dismiss() }
            dialog.show()
        }

    private suspend fun downloadAndInstall(
        context: Context,
        candidate: UpdateCandidate,
    ) {
        if (!ApkInstaller.canInstall(context)) {
            withContext(Dispatchers.Main) { showUnknownSources(context) }
            return
        }

        val job = currentCoroutineContext().job
        val dialog =
            withContext(Dispatchers.Main) {
                DialogHelper.progressDialog(context, context.getString(R.string.update_downloading)).apply {
                    setButton(AlertDialog.BUTTON_NEGATIVE, context.getString(R.string.button_cancel)) { _, _ -> job.cancel() }
                    show()
                }
            }

        try {
            val result =
                UpdateController.download(context, candidate) { read, total ->
                    val percent = if (total > 0) ((read * 100) / total).toInt() else 0
                    withContext(Dispatchers.Main) {
                        DialogHelper.updateProgressMessage(
                            dialog,
                            context.getString(R.string.update_downloading_progress, percent),
                        )
                    }
                }

            result.fold(
                onSuccess = { apk ->
                    if (!UpdateController.install(context, apk)) {
                        showError(context, context.getString(R.string.update_install_failed))
                    }
                },
                onFailure = { error -> showError(context, error.message.orEmpty()) },
            )
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { dialog.dismiss() }
        }
    }

    private suspend fun showError(
        context: Context,
        reason: String,
    ) {
        withContext(Dispatchers.Main) {
            DialogHelper.show(
                context,
                context.getString(R.string.update_error_title),
                context.getString(R.string.update_error_message, reason),
            )
        }
    }

    private fun showUnknownSources(context: Context) {
        AlertDialog
            .Builder(context)
            .setTitle(R.string.update_unknown_sources_title)
            .setMessage(R.string.update_unknown_sources_message)
            .setNegativeButton(R.string.button_cancel, null)
            .setPositiveButton(R.string.button_ok) { _, _ ->
                try {
                    context.startActivity(ApkInstaller.unknownSourcesIntent(context))
                } catch (ex: Exception) {
                    Timber.e(ex, "Unable to open the unknown sources settings")
                }
            }.create()
            .show()
    }
}
