package com.neilturner.aerialviews.ui.settings

/**
 * What the screen is currently doing.
 *
 * Only the busy states: an outcome is shown as a one-off dialog and then the screen is idle again,
 * so there is no terminal state to leave behind.
 */
sealed interface DefaultScreensaverUiState {
    data object Idle : DefaultScreensaverUiState

    /** Waiting on the ADB connection, and possibly on the system approval prompt. */
    data object Authorising : DefaultScreensaverUiState

    /** Writing the settings and reading them back. */
    data object Applying : DefaultScreensaverUiState
}
