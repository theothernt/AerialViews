package com.neilturner.aerialviews.ui.overlays.xml

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isNotEmpty
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.models.enums.OverlayType
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.services.weather.ForecastType
import com.neilturner.aerialviews.services.weather.WeatherEvent
import com.neilturner.aerialviews.ui.helpers.ColourHelper
import com.neilturner.aerialviews.ui.helpers.FontHelper
import com.neilturner.aerialviews.ui.helpers.OverlayOpacityHelper
import com.neilturner.aerialviews.ui.overlays.SvgImageView
import com.neilturner.aerialviews.ui.overlays.state.WeatherOverlayState
import timber.log.Timber

class WeatherNowOverlay
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0,
    ) : LinearLayout(context, attrs, defStyleAttr) {
        var type = OverlayType.WEATHER1
        private var overlayItems: List<OverlayItem> = emptyList()
        private var layout = ""
        private var previousWeather: WeatherEvent? = null
        var isHidden = false

        // Layout constants
        private val fadeAnimationDuration = 300L
        private val visibleAlpha = OverlayOpacityHelper.visibleAlpha(context)
        private val itemMargin = 16 // dp between text items
        private val iconScale = 1.3f // multiplier relative to text height

        // Extra top padding to give room for superscript-like characters such
        // as the degree symbol (°) when includeFontPadding is false.
        private val superscriptExtraPaddingDp = 2f

        private var font = ""
        private var size = 0f
        private var weight = ""

        sealed class OverlayItem {
            data class TextItem(
                val text: String,
            ) : OverlayItem()

            data class ImageItem(
                val imageResId: Int,
            ) : OverlayItem()
        }

        init {
            orientation = HORIZONTAL
            // Start visible by default. ScreenController owns auto-hide and will
            // fade this view when that feature is enabled.
            // Alpha is assigned by OverlayHelper for every slot, so it is not set here.
        }

        fun style(
            font: String,
            size: Float,
            weight: String,
        ) {
            this.font = font
            this.size = size
            this.weight = weight
        }

        // Read from prefs with the other style attributes so every update picks up the
        // current colour, matching how GeneralPrefs.fontTypeface is resolved above
        private val colour: Int
            get() = ColourHelper.overlayColour(GeneralPrefs.overlayColour)

        fun layout(layout: String) {
            this.layout = layout
        }

        fun render(state: WeatherOverlayState) {
            Timber.d("${state.event}")
            updateWeather(state.event)
        }

        private fun updateWeather(weather: WeatherEvent) {
            if (layout.isEmpty()) return
            if (weather.temperature.isEmpty()) return

            val allowFadeAnimation = OverlayOpacityHelper.isVisible(alpha, visibleAlpha)

            // Check if the new weather data is the same as the previous data
            if (previousWeather == weather) {
                Timber.d("Weather data unchanged, skipping UI update")
                return
            }

            // If this is the first weather update, fade in directly
            if (previousWeather == null) {
                previousWeather = weather
                updateOverlayContent(weather)
                if (allowFadeAnimation && !isHidden) {
                    animate()
                        .alpha(visibleAlpha)
                        .setDuration(fadeAnimationDuration)
                        .start()
                }
                return
            }

            // Store current weather for next comparison
            previousWeather = weather

            // Fade out
            if (!allowFadeAnimation || isHidden) {
                updateOverlayContent(weather)
                return
            }

            animate()
                .alpha(0f)
                .setDuration(fadeAnimationDuration)
                .withEndAction {
                    // Update content when fade out is complete
                    updateOverlayContent(weather)

                    // Fade back in
                    if (!isHidden) {
                        animate()
                            .alpha(visibleAlpha)
                            .setDuration(fadeAnimationDuration)
                            .start()
                    }
                }.start()
        }

        private fun updateOverlayContent(weather: WeatherEvent) {
            overlayItems = emptyList()

            layout.split(",").forEach { item ->
                val trimmedItem = item.trim()
                try {
                    val forecastType = ForecastType.valueOf(trimmedItem)
                    when (forecastType) {
                        ForecastType.CITY -> {
                            overlayItems = overlayItems + OverlayItem.TextItem(weather.city)
                        }

                        ForecastType.TEMPERATURE -> {
                            overlayItems = overlayItems + OverlayItem.TextItem(weather.temperature)
                        }

                        ForecastType.ICON -> {
                            overlayItems = overlayItems + OverlayItem.ImageItem(weather.icon)
                        }

                        ForecastType.SUMMARY -> {
                            overlayItems = overlayItems + OverlayItem.TextItem(weather.summary)
                        }

                        ForecastType.EMPTY -> { /* Do nothing */ }
                    }
                } catch (e: IllegalArgumentException) {
                    Timber.e("Invalid weather info item: $trimmedItem")
                }
            }

            setupViews()
        }

        private fun setupViews() {
            removeAllViews()
            val iconSize = calculateIconSize(size)
            overlayItems.forEach { item ->
                when (item) {
                    is OverlayItem.TextItem -> {
                        val textView =
                            TextView(context).apply {
                                text = item.text
                                includeFontPadding = false
                            }
                        TextViewCompat.setTextAppearance(textView, R.style.OverlayText)

                        val params = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                        params.gravity = android.view.Gravity.CENTER_VERTICAL

                        // Check if this item should have a margin
                        // No margin if previous item is an image or if this is the first item
                        val previousItemIsImage =
                            overlayItems.indexOf(item) > 0 &&
                                overlayItems[overlayItems.indexOf(item) - 1] is OverlayItem.ImageItem

                        if (isNotEmpty() && !previousItemIsImage) {
                            params.leftMargin = itemMargin
                        }

                        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
                        textView.typeface = FontHelper.getTypeface(context, GeneralPrefs.fontTypeface, weight)
                        // After setTextAppearance() above, which resets the text colour
                        textView.setTextColor(colour)
                        val textViewOffset = FontHelper.getFontVerticalOffset(context, GeneralPrefs.fontTypeface, textView.textSize)
                        val superscriptExtraPx = (superscriptExtraPaddingDp * resources.displayMetrics.density).toInt()
                        textView.updatePadding(0, textViewOffset + superscriptExtraPx, 0, -(textViewOffset + superscriptExtraPx))
                        textView.layoutParams = params

                        Timber.d("Adding text view with text: ${item.text}")
                        addView(textView)
                    }

                    is OverlayItem.ImageItem -> {
                        // Use our custom SvgImageView instead of regular ImageView
                        val imageView =
                            SvgImageView(context).apply {
                                setSvgResource(item.imageResId)
                                setTintColour(colour)
                            }

                        val params = LayoutParams(iconSize, iconSize)
                        params.gravity = android.view.Gravity.BOTTOM

                        imageView.layoutParams = params
                        imageView.scaleType = ImageView.ScaleType.FIT_CENTER

                        addView(imageView)
                    }
                }
            }
        }

        private fun calculateIconSize(size: Float): Int {
            // Get text metrics for the given size
            val textPaint =
                TextView(context)
                    .apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
                        typeface = FontHelper.getTypeface(context, GeneralPrefs.fontTypeface, weight)
                    }.paint

            // Calculate approximate text height based on text metrics
            val textHeight = textPaint.fontMetrics.let { it.descent - it.ascent }

            // Use text height directly for icon size to maintain visual balance
            val iconSize = textHeight * iconScale
            Timber.d("Text size: ${size}sp, Text height: $textHeight, Icon size: $iconSize")
            return iconSize.toInt()
        }
    }
