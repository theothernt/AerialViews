package com.neilturner.aerialviews.ui.overlays.xml

import android.content.Context
import android.graphics.Bitmap
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatTextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.models.enums.NowPlayingFormat
import com.neilturner.aerialviews.models.enums.OverlayType
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.services.MusicEvent
import com.neilturner.aerialviews.ui.helpers.ColourHelper
import com.neilturner.aerialviews.ui.helpers.FontHelper
import com.neilturner.aerialviews.ui.helpers.OverlayOpacityHelper
import com.neilturner.aerialviews.ui.overlays.SvgImageView
import com.neilturner.aerialviews.ui.overlays.state.NowPlayingOverlayState
import com.neilturner.aerialviews.ui.overlays.utils.NowPlayingFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

class NowPlayingOverlay
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0,
    ) : LinearLayout(context, attrs, defStyleAttr) {
        var type = OverlayType.MUSIC1
        var format = NowPlayingFormat.DISABLED
        var isHidden = false

        private var trackInfo = MusicEvent()
        private var shouldUpdate = false
        private var isUpdating = false
        private val visibleAlpha = OverlayOpacityHelper.visibleAlpha(context)
        private val prefs = GeneralPrefs

        private val albumArtView: ImageView
        private val placeholderView: SvgImageView
        private val textView: AppCompatTextView

        private var scopeJob = SupervisorJob()
        private var mainScope = CoroutineScope(Dispatchers.Main + scopeJob)

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isGone = true

            albumArtView =
                ImageView(context).apply {
                    isGone = true
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }

            placeholderView =
                SvgImageView(context).apply {
                    isGone = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setSvgResource(R.drawable.ic_now_playing_music)
                    setTintColour(ColourHelper.overlayColour(GeneralPrefs.overlayColour))
                }

            textView =
                AppCompatTextView(context).apply {
                    TextViewCompat.setTextAppearance(this, R.style.OverlayText)
                }

            addView(albumArtView)
            addView(placeholderView)
            addView(textView)
        }

        fun style(
            font: String,
            size: Float,
            weight: String,
        ) {
            textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            textView.typeface = FontHelper.getTypeface(context, font, weight)
            textView.includeFontPadding = false
            val offset = FontHelper.getFontVerticalOffset(context, font, textView.textSize)
            textView.updatePadding(0, offset, 0, -offset)
            val marginPx = context.resources.getDimensionPixelSize(R.dimen.screen_border_padding)
            val screenWidth = context.resources.displayMetrics.widthPixels
            textView.maxWidth = screenWidth - marginPx * 2
        }

        fun updateFormat(format: NowPlayingFormat?) {
            this.format = format ?: NowPlayingFormat.DISABLED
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
            scopeJob.cancel()
        }

        fun render(state: NowPlayingOverlayState) {
            val newTrackInfo = state.event
            if (trackInfo != newTrackInfo) {
                val onlyArtChanged =
                    !isUpdating &&
                        newTrackInfo.isPlaying &&
                        newTrackInfo.copy(albumArt = null) == trackInfo.copy(albumArt = null)
                trackInfo = newTrackInfo
                // Art that arrived on a later poll is swapped in place, without fading the line
                if (onlyArtChanged) {
                    updateAlbumArt(trackInfo.albumArt, trackInfo.showArtPlaceholder)
                    return
                }
                if (!isUpdating) {
                    mainScope.launch { updateNowPlaying() }
                } else {
                    shouldUpdate = true
                }
            }
        }

        private suspend fun updateNowPlaying() {
            isUpdating = true

            if (OverlayOpacityHelper.isVisible(alpha, visibleAlpha)) {
                fadeOut()
            }

            shouldUpdate = false
            val shouldFadeIn = updateContent()

            if (shouldFadeIn && !OverlayOpacityHelper.isVisible(alpha, visibleAlpha)) {
                fadeIn()
            }

            animateOverlays()

            isUpdating = false

            if (shouldUpdate) {
                updateNowPlaying()
            }
        }

        private fun animateOverlays() {
            val layout: ConstraintLayout = parent as ConstraintLayout

            TransitionManager.beginDelayedTransition(
                layout,
                TransitionSet().apply {
                    ordering = TransitionSet.ORDERING_TOGETHER
                    addTransition(Fade())
                    addTransition(ChangeBounds())
                    duration = 300
                },
            )

            if (isHidden) {
                Timber.i("$type: Skipping visibility change, overlay is hidden")
                return
            }

            if (!isGone && textView.text.isNullOrBlank()) {
                Timber.i("$type: Transition... GONE")
                isGone = true
            } else if (isGone && !textView.text.isNullOrBlank()) {
                Timber.i("$type: Transition... VISIBLE")
                isVisible = true
            }
        }

        private suspend fun fadeOut() {
            animate().alpha(0f).setDuration(300).start()
            Timber.i("$type: Fading out...")
            delay(300.milliseconds)
        }

        private suspend fun fadeIn() {
            if (isHidden) {
                Timber.i("$type: Skipping fade-in, overlay is hidden")
                return
            }
            animate().alpha(visibleAlpha).setDuration(300).start()
            Timber.i("$type: Fading in...")
            delay(300.milliseconds)
        }

        private fun updateContent(): Boolean {
            val updatedText =
                NowPlayingFormatter.format(
                    artist = trackInfo.artist,
                    song = trackInfo.song,
                    format = format,
                    shortenTrackName = prefs.nowPlayingShortenTrackName,
                )
            val hasText = updatedText.isNotBlank()
            if (hasText) {
                Timber.i("$type: Set new track info...")
                textView.text = updatedText
            } else {
                Timber.i("$type: Set text to NULL")
                textView.text = null
            }
            updateAlbumArt(trackInfo.albumArt, trackInfo.showArtPlaceholder)
            return hasText
        }

        private fun updateAlbumArt(
            albumArt: Bitmap?,
            showPlaceholder: Boolean,
        ) {
            if (albumArt == null && !showPlaceholder) {
                albumArtView.isGone = true
                albumArtView.setImageDrawable(null)
                placeholderView.isGone = true
                textView.layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                return
            }

            // Album art is square, sized relative to the text so it scales with the font size
            val artSize = (textView.lineHeight * 2.5f).toInt()
            if (albumArt != null) {
                albumArtView.layoutParams = LayoutParams(artSize, artSize)
                albumArtView.setImageBitmap(albumArt)
                albumArtView.isVisible = true
                placeholderView.isGone = true
            } else {
                albumArtView.isGone = true
                albumArtView.setImageDrawable(null)
                placeholderView.layoutParams = LayoutParams(artSize, artSize)
                placeholderView.isVisible = true
            }

            textView.layoutParams =
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = 12.dpToPx()
                }
        }

        private fun Int.dpToPx(): Int =
            TypedValue
                .applyDimension(TypedValue.COMPLEX_UNIT_DIP, this.toFloat(), resources.displayMetrics)
                .toInt()
    }
