package com.neilturner.aerialviews.ui.overlays.xml

import android.content.Context
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.util.AttributeSet
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatTextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.models.enums.OverlayType
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.ui.helpers.FontHelper
import com.neilturner.aerialviews.ui.helpers.OverlayOpacityHelper
import com.neilturner.aerialviews.ui.overlays.state.MessageOverlayState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

class MessageOverlay : AppCompatTextView {
    var type = OverlayType.EMPTY

    private var currentMessage = MessageOverlayState()
    private val prefs = GeneralPrefs
    private var shouldUpdate = false
    private var isUpdating = false
    private val visibleAlpha = OverlayOpacityHelper.visibleAlpha(context)
    private var scopeJob = SupervisorJob()
    private var mainScope = CoroutineScope(Dispatchers.Main + scopeJob)
    private var clearJob: Job? = null

    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr,
    )

    init {
        TextViewCompat.setTextAppearance(this, R.style.OverlayText)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (scopeJob.isCancelled) {
            scopeJob = SupervisorJob()
            mainScope = CoroutineScope(Dispatchers.Main + scopeJob)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        clearJob?.cancel()
        scopeJob.cancel()
    }

    fun message(message: String) {
        text = message
        alpha = visibleAlpha
        isVisible = message.isNotBlank()
    }

    fun render(state: MessageOverlayState) {
        if (currentMessage != state) {
            currentMessage = state
            requestUpdate()
        }
    }

    private fun requestUpdate() {
        clearJob?.cancel()
        clearJob = null

        if (!isUpdating) {
            mainScope.launch { updateMessage() }
        } else {
            shouldUpdate = true
        }
    }

    private suspend fun updateMessage() {
        isUpdating = true
        clearJob?.cancel()
        clearJob = null
        shouldUpdate = false

        if (!prefs.messageAnimateChanges) {
            animate().cancel()
            clearAnimation()
            updateTextAndStyle()
            applyVisibilityImmediate()
            scheduleAutoClear()
            isUpdating = false
            if (shouldUpdate) {
                updateMessage()
            }
            return
        }

        if (isGone) {
            alpha = 0f
        } else if (OverlayOpacityHelper.isVisible(alpha, visibleAlpha)) {
            fadeOut()
        }

        updateTextAndStyle()

        if (!text.isNullOrBlank() && !OverlayOpacityHelper.isVisible(alpha, visibleAlpha)) {
            fadeIn()
        }

        animateOverlays()
        scheduleAutoClear()

        isUpdating = false
        if (shouldUpdate) {
            updateMessage()
        }
    }

    private fun scheduleAutoClear() {
        val durationSeconds = currentMessage.duration
        if (!text.isNullOrBlank() && durationSeconds != null && durationSeconds > 0) {
            clearJob =
                mainScope.launch {
                    delay((durationSeconds * 1000L).milliseconds)
                    if (!text.isNullOrBlank()) {
                        Timber.i("$type: Auto-clearing message after $durationSeconds seconds")
                        clearJob = null
                        currentMessage = currentMessage.copy(text = "", duration = 0)
                        requestUpdate()
                    }
                }
        }
    }

    private fun animateOverlays() {
        val layout = parent as? ConstraintLayout ?: return

        TransitionManager.beginDelayedTransition(
            layout,
            TransitionSet().apply {
                ordering = TransitionSet.ORDERING_TOGETHER
                addTransition(Fade())
                addTransition(ChangeBounds())
                duration = 300
            },
        )

        if (!isGone && text.isNullOrBlank()) {
            Timber.i("$type: Transition... GONE")
            isGone = true
        } else if (isGone && !text.isNullOrBlank()) {
            Timber.i("$type: Transition... VISIBLE")
            isVisible = true
        }
    }

    private suspend fun fadeOut() {
        animate()
            .alpha(0f)
            .setDuration(300)
            .start()
        Timber.i("$type: Fading out...")
        delay(300.milliseconds)
    }

    private suspend fun fadeIn() {
        animate()
            .alpha(visibleAlpha)
            .setDuration(300)
            .start()
        Timber.i("$type: Fading in...")
        delay(300.milliseconds)
    }

    private fun updateTextAndStyle() {
        val message = currentMessage.text

        // Font size
        currentMessage.textSize?.let { applyTextSize(it) }

        // Font weight
        currentMessage.textWeight?.let { applyTextWeight(it) }

        // Message
        if (message.isNotEmpty()) {
            Timber.i("$type: Set new message: '$message'")
            text = message
        } else {
            Timber.i("$type: Clearing message")
            text = null
        }
    }

    private fun applyVisibilityImmediate() {
        if (text.isNullOrBlank()) {
            alpha = 0f
            isGone = true
        } else {
            alpha = visibleAlpha
            isVisible = true
        }
    }

    private fun applyTextSize(sizeValue: Int) {
        val sizeInSp = sizeValue.toFloat()
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeInSp)
    }

    private fun applyTextWeight(weightValue: Int) {
        typeface = FontHelper.getTypeface(context, prefs.fontTypeface, weightValue)
        val offset = FontHelper.getFontVerticalOffset(context, prefs.fontTypeface, textSize)
        updatePadding(0, offset, 0, -offset)
    }
}
