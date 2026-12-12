package com.neilturner.aerialviews.ui.helpers

import android.content.Context
import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.databinding.DialogProgressBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DialogHelper {
    suspend fun showOnMain(
        context: Context,
        title: String,
        message: String,
    ) = withContext(Dispatchers.Main) {
        show(context, title, message)
    }

    fun show(
        context: Context,
        title: String,
        message: String,
    ) {
        AlertDialog.Builder(context).apply {
            setTitle(title)
            setMessage(message)
            setPositiveButton(R.string.button_ok, null)
            create()
            show()
        }
    }

    /**
     * Asks before an action that changes something outside the app.
     *
     * Cancel takes the initial focus, so a stray OK press on a remote cannot commit the change.
     */
    fun confirm(
        context: Context,
        title: String,
        message: String,
        positiveLabel: String,
        onConfirm: () -> Unit,
    ) {
        val dialog =
            AlertDialog
                .Builder(context)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(R.string.button_cancel, null)
                .setPositiveButton(positiveLabel) { _, _ -> onConfirm() }
                .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
        }
        dialog.show()
    }

    fun progressDialog(
        context: Context,
        loadingMessage: String,
    ): AlertDialog {
        val binding = DialogProgressBinding.inflate(LayoutInflater.from(context))
        binding.loadingMessage.text = loadingMessage
        return AlertDialog
            .Builder(context)
            .setView(binding.root)
            .setCancelable(false)
            .create()
    }

    fun updateProgressMessage(
        dialog: AlertDialog,
        message: String,
    ) {
        dialog.findViewById<android.widget.TextView>(R.id.loading_message)?.text = message
    }
}
