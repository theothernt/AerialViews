package com.neilturner.aerialviews.ui.core

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.enums.ProgressBarLocation
import com.neilturner.aerialviews.models.enums.ProgressBarType
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.models.videos.AerialMedia
import com.neilturner.aerialviews.services.philips.PhilipsMediaCodecAdapterFactory
import com.neilturner.aerialviews.ui.controls.ProgressBarEvent
import com.neilturner.aerialviews.ui.controls.ProgressState
import com.neilturner.aerialviews.ui.helpers.LocaleHelper
import com.neilturner.aerialviews.ui.helpers.PermissionHelper
import com.neilturner.aerialviews.ui.helpers.RefreshRateHelper
import com.neilturner.aerialviews.ui.helpers.VolumeHelper
import com.neilturner.aerialviews.utils.DreamTiming
import com.neilturner.aerialviews.utils.FirebaseHelper
import com.neilturner.aerialviews.utils.PlaybackTiming
import com.neilturner.aerialviews.utils.StallTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import me.kosert.flowbus.GlobalBus
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

@Suppress("SameParameterValue")
class VideoPlayerView
    @OptIn(UnstableApi::class)
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0,
    ) : PlayerView(context.applicationContext, attrs, defStyleAttr),
        Player.Listener {
        private val exoPlayer: ExoPlayer
        private val surfaceView = SurfaceView(context.applicationContext)
        private val textureView = TextureView(context.applicationContext)
        private var usingTextureSurface = false
        private var state = VideoState()

        private var listener: OnVideoPlayerEventListener? = null
        private var almostFinishedRunnable =
            Runnable {
                listener?.onVideoAlmostFinished()
            }
        private var canChangePlaybackSpeedRunnable = Runnable { this.canChangePlaybackSpeed = true }
        private var onErrorRunnable =
            Runnable {
                listener?.onVideoError()
            }
        private val refreshRateHelper by lazy { RefreshRateHelper(context) }
        private val stallTracker = StallTracker()
        private var stallWatchdogActive = false
        private var lastStallSampleAt = 0L
        private val stallCheckRunnable = Runnable { checkForStall() }
        private val mainScope = CoroutineScope(Dispatchers.Main + Job())
        private var isDestroyed = false
        private var canChangePlaybackSpeed = true
        private var playbackSpeed = GeneralPrefs.playbackSpeed
        private var pausedTimestamp: Long = 0
        private var wasPlaying = false
        private val volumeHelper =
            VolumeHelper(
                getVolume = { exoPlayer.volume },
                setVolume = { v -> exoPlayer.volume = v },
            )
        private var forcedMuted = false
        private var currentMedia: AerialMedia? = null
        private var separateAudioFailed = false

        private val progressBar =
            GeneralPrefs.progressBarLocation != ProgressBarLocation.DISABLED && GeneralPrefs.progressBarType != ProgressBarType.PHOTOS

        private var isMuted = !GeneralPrefs.playsVideoAudio

        init {
            // Use applicationContext to prevent activity context leaks
            exoPlayer = VideoPlayerHelper.buildPlayer(context.applicationContext, GeneralPrefs)

            player = exoPlayer
            player?.addListener(this)
            player?.repeatMode = Player.REPEAT_MODE_OFF

            controllerAutoShow = false
            useController = false
            resizeMode = VideoPlayerHelper.getResizeMode(GeneralPrefs.videoScale)

            // The layout uses surface_type="none", so the surfaces are owned here:
            // SurfaceView for ordinary video, TextureView for quarter-turn rotated
            // video whose buffer transform some hardware composers mishandle. They
            // live in PlayerView's exo_content_frame, which is the
            // AspectRatioFrameLayout that pillarboxes the video.
            val contentFrame =
                findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_content_frame) ?: this
            contentFrame.addView(
                surfaceView,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            contentFrame.addView(
                textureView,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            textureView.visibility = View.GONE
            // Match the lifecycle Media3's PlayerView applies to its own SurfaceView (API 34+):
            // without it the surface is resized/recreated in ways that intermittently break the
            // hole punch during the loading-view fade-out (gradient strip blackens first).
            if (Build.VERSION.SDK_INT >= 34) {
                surfaceView.setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT)
            }
            exoPlayer.setVideoSurfaceView(surfaceView)
        }

        fun release() {
            if (isDestroyed) return

            Timber.i("Releasing VideoPlayerView...")
            isDestroyed = true
            pause()
            exoPlayer.setVideoSurface(null)
            // Release ExoPlayer to stop internal threads
            // exoPlayer.release()
            player?.release()
            // Clear surface view to break context reference chain
            player = null
            // Cancel coroutine scope to prevent lambda callbacks from leaking
            mainScope.cancel()
            // Clear all callbacks to prevent context references
            removeCallbacks(almostFinishedRunnable)
            removeCallbacks(canChangePlaybackSpeedRunnable)
            removeCallbacks(onErrorRunnable)
            stopStallWatchdog()
            // Clear listener
            listener = null
            currentMedia = null
            cancelVolumeFade()
        }

        fun setVideo(media: AerialMedia) {
            // A pending finish timer belongs to the previous video, not this one.
            removeCallbacks(almostFinishedRunnable)
            stopStallWatchdog()
            state = VideoState() // Reset params for each video
            state.type = media.source
            state.isLive = media.isLive
            currentMedia = media
            separateAudioFailed = false
            cancelVolumeFade()
            resetSurfaceAlpha()
            resetRotation()
            applySurfaceForRotation(null)

            if (GeneralPrefs.philipsDolbyVisionFix) {
                PhilipsMediaCodecAdapterFactory.mediaUrl = media.uri.toString()
            }

            prepareMediaSource(media)
        }

        private fun prepareMediaSource(media: AerialMedia) {
            VideoPlayerHelper.setupMediaSource(
                context,
                exoPlayer,
                media,
                includeSeparateAudio = !separateAudioFailed,
            )
            applyMuteState()

            // Disable subtitles/text tracks by default
            VideoPlayerHelper.disableTextTrack(exoPlayer)

            player?.prepare()
        }

        val mutedState: Boolean
            get() = isMuted

        fun setMuteState(
            forcedMute: Boolean,
            muted: Boolean,
        ) {
            forcedMuted = forcedMute
            isMuted = muted
            applyMuteState()
        }

        fun increaseSpeed() = changeSpeed(true)

        fun decreaseSpeed() = changeSpeed(false)

        fun seekForward() = seek()

        fun seekBackward() = seek(true)

        fun toggleMute() {
            cancelVolumeFade()
            if (forcedMuted) {
                applyMuteState()
                return
            }
            if (isMuted) {
                if (GeneralPrefs.muteRemovesAudioTrack) {
                    VideoPlayerHelper.toggleAudioTrack(exoPlayer, false)
                }
                exoPlayer.volume = GeneralPrefs.videoVolume.toFloat() / 100
                isMuted = false
            } else {
                if (GeneralPrefs.muteRemovesAudioTrack) {
                    VideoPlayerHelper.toggleAudioTrack(exoPlayer, true)
                }
                exoPlayer.volume = 0f
                isMuted = true
            }
        }

        fun restart() {
            // Ignore if there is nothing to restart (eg. before the first video, or after it ended)
            if (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.playbackState == Player.STATE_ENDED) return
            exoPlayer.seekTo(0)
            // Restart always resumes playback, even if the video was paused
            exoPlayer.playWhenReady = true
            // Recalculate remaining time and restart timer
            setupAlmostFinishedRunnable()
        }

        fun fadeOutAudio(duration: Long) {
            if (isMuted || forcedMuted) return
            volumeHelper.fadeOut(durationMs = duration)
        }

        /**
         * Fades the video surface itself to transparent over [durationMs], for the item fade-out.
         *
         * The fade-out also raises the loading view, but that view sits in the window layer above
         * the hole punched for this SurfaceView. On some hardware compositors the window layer's
         * alpha is then presented only over part of the screen - the gradient strip darkens to
         * black while the video stays bright, and the rest cuts to black at the end of the fade.
         * Fading the surface layer itself makes the picture dim through its own layer, in step with
         * the loading view, whichever path the compositor takes. Reset by [setVideo], while the
         * loading view is still opaque over the incoming item.
         */
        fun fadeOutSurface(duration: Long) {
            val surface = activeSurfaceView()
            Timber.i("fadeOutSurface: %s alpha=%s duration=%s", surface.javaClass.simpleName, surface.alpha, duration)
            surface.animate().cancel()
            surface
                .animate()
                .alpha(0f)
                .setStartDelay(0)
                .setDuration(duration)
                .withEndAction { Timber.i("fadeOutSurface end: alpha=%s", surface.alpha) }
                .start()
        }

        private fun activeSurfaceView(): View = if (usingTextureSurface) textureView else surfaceView

        private fun resetSurfaceAlpha() {
            surfaceView.animate().cancel()
            textureView.animate().cancel()
            surfaceView.alpha = 1f
            textureView.alpha = 1f
        }

        private fun applyMuteState() {
            val shouldMute = forcedMuted || isMuted
            if (shouldMute) {
                if (GeneralPrefs.muteRemovesAudioTrack) {
                    VideoPlayerHelper.toggleAudioTrack(exoPlayer, true)
                }
                exoPlayer.volume = 0f
            } else {
                if (GeneralPrefs.muteRemovesAudioTrack) {
                    VideoPlayerHelper.toggleAudioTrack(exoPlayer, false)
                }
                exoPlayer.volume = GeneralPrefs.videoVolume.toFloat() / 100
            }
        }

        fun setOnPlayerListener(listener: OnVideoPlayerEventListener?) {
            this.listener = listener
        }

        fun start() {
            exoPlayer.playWhenReady = true
            startStallWatchdog()
        }

        fun pause() {
            wasPlaying = exoPlayer.playWhenReady
            exoPlayer.playWhenReady = false
            pausedTimestamp = System.currentTimeMillis()
            removeCallbacks(almostFinishedRunnable)
            stopStallWatchdog()
        }

        fun resume() {
            if (wasPlaying) {
                exoPlayer.playWhenReady = true
                // Recalculate remaining time and restart timer
                setupAlmostFinishedRunnable()
            }
        }

        /**
         * Pauses playback and cancels the item's finish timer without releasing the player, so the
         * codec stays warm for the next video. Used while a photo is on screen: an unsuspended
         * video keeps playing (or looping) invisibly and reports a finish against the photo.
         */
        fun suspendPlayback() {
            removeCallbacks(almostFinishedRunnable)
            stopStallWatchdog()
            exoPlayer.playWhenReady = false
        }

        fun stop() {
            removeCallbacks(almostFinishedRunnable)
            stopStallWatchdog()
            exoPlayer.stop()
        }

        val currentPosition
            get() = exoPlayer.currentPosition.toInt()

        override fun onRenderedFirstFrame() {
            DreamTiming.mark("video.firstFrame")
        }

        @OptIn(UnstableApi::class)
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_IDLE -> {
                    Timber.i("Idle...")
                }

                Player.STATE_ENDED -> {
                    Timber.i("Playback ended...")
                    if (isLiveStream) {
                        // A live stream that reports an end (eg. its window closed) must not be
                        // swapped out like a clip: reloading is what shows the black flash.
                        Timber.i("Live stream ended, not treating it as the end of the item")
                    } else if (player?.repeatMode == Player.REPEAT_MODE_OFF) {
                        listener?.onVideoAlmostFinished()
                    }
                }

                Player.STATE_READY -> {}

                Player.STATE_BUFFERING -> {
                    Timber.i("Buffering...")
                    if (progressBar) GlobalBus.post(ProgressBarEvent(ProgressState.PAUSE))
                }
            }

            if (playbackState == Player.STATE_READY) {
                emitTrackMetadata()
            }

            if (!state.prepared && playbackState == Player.STATE_READY) {
                Timber.i("Preparing...")

                // Waiting for... https://youtrack.jetbrains.com/issue/KT-19627/Object-name-based-destructuring
                val result = VideoPlayerHelper.calculatePlaybackParameters(exoPlayer, GeneralPrefs, state.type)
                state.startPosition = result.first
                state.endPosition = result.second

                // Dynamically set repeat mode based on whether it's a short video that should loop
                val maxVideoLength = GeneralPrefs.maxVideoLength.toLong() * 1000
                val isLengthLimited = maxVideoLength >= 10000
                val isShortVideo = exoPlayer.duration in 1..<maxVideoLength
                if (isShortVideo && isLengthLimited && GeneralPrefs.loopShortVideos) {
                    player?.repeatMode = Player.REPEAT_MODE_ALL
                } else {
                    player?.repeatMode = Player.REPEAT_MODE_OFF
                }

                state.prepared = true

                if (state.startPosition > 0) {
                    Timber.i("Seeking to ${state.startPosition.milliseconds}")
                    player?.seekTo(state.startPosition)
                    return // Let the next STATE_READY (post-seek) handle the rest
                }
            }

            // Video is buffered, ready to play
            if (exoPlayer.playWhenReady && playbackState == Player.STATE_READY) {
                if (exoPlayer.isPlaying) {
                    Timber.i("Ready, Playing...")

                    if (GeneralPrefs.refreshRateSwitching &&
                        PermissionHelper.hasSystemOverlayPermission(
                            context,
                        )
                    ) {
                        // VideoPlayerHelper.setRefreshRate(context, exoPlayer.videoFormat?.frameRate)
                        refreshRateHelper.setRefreshRate(exoPlayer.videoFormat?.frameRate)
                    }

                    if (!state.ready) {
                        DreamTiming.mark("video.prepared")
                        listener?.onVideoPrepared()
                        state.ready = true
                    }

                    setupAlmostFinishedRunnable()
                } else {
                    Timber.i("Preparing again...")
                }
            }
        }

        override fun onMediaItemTransition(
            mediaItem: MediaItem?,
            reason: Int,
        ) {
            when (reason) {
                Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> {
                    Timber.i("Reason: Playlist changed")
                }

                Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> {
                    Timber.i("Reason: Seek to new media item")
                }

                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> {
                    Timber.i("Reason: Auto transition")
                }

                Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> {
                    state.loopCount++
                    Timber.i("Reason: Looping video, count: ${state.loopCount}")
                    if (exoPlayer.isPlaying) {
                        setupAlmostFinishedRunnable()
                    }
                }
            }
            super.onMediaItemTransition(mediaItem, reason)
        }

        override fun onPlayerError(error: PlaybackException) {
            super.onPlayerError(error)
            removeCallbacks(almostFinishedRunnable)
            stopStallWatchdog()

            if (retryWithoutSeparateAudio()) return

            FirebaseHelper.crashlyticsException(error.cause)

            post(onErrorRunnable)
        }

        // A broken audio stream fails the whole merged source, so give the video
        // one more chance on its own rather than skipping it entirely
        private fun retryWithoutSeparateAudio(): Boolean {
            val media = currentMedia ?: return false
            if (separateAudioFailed || media.audioUri == null || !GeneralPrefs.playsVideoAudio) {
                return false
            }

            Timber.w("Playback failed with a separate audio stream, retrying video only: ${media.audioUri}")
            separateAudioFailed = true
            state.prepared = false
            state.loopCount = 0
            prepareMediaSource(media)
            return true
        }

        override fun onPlayerErrorChanged(error: PlaybackException?) {
            super.onPlayerErrorChanged(error)
            error?.let { Timber.e(it) }
        }

        @Suppress("DEPRECATION")
        @OptIn(UnstableApi::class)
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            super.onVideoSizeChanged(videoSize)

            val w = videoSize.width
            val h = videoSize.height
            Timber.i("Video size: ${w}x$h, unappliedRotationDegrees=${videoSize.unappliedRotationDegrees}")

            // Deferred so the view has been laid out and width/height are measured.
            post { applyPortraitOrientation(w, h) }
        }

        /**
         * Applies the "portrait video rotation fix" for a video the firmware renders sideways.
         *
         * Media3 applies any container rotation itself, so [Format.rotationDegrees] tells us
         * whether it has already done so. It is deprecated but remains the only way to reach
         * that value: `VideoSize.unappliedRotationDegrees` is always 0 because the player
         * pre-applies the rotation before reporting. If Media3 ever drops this field the fix
         * will simply stop engaging for rotated files rather than mis-rotating them.
         */
        @OptIn(UnstableApi::class)
        @Suppress("DEPRECATION")
        private fun applyPortraitOrientation(
            videoW: Int,
            videoH: Int,
        ) {
            val formatRotation = exoPlayer.videoFormat?.rotationDegrees
            applySurfaceForRotation(formatRotation)
            val fix =
                PortraitVideoOrientation.resolve(
                    videoWidth = videoW,
                    videoHeight = videoH,
                    containerRotationDegrees = formatRotation,
                    enabledDegrees =
                        PortraitVideoOrientation.parseDegrees(GeneralPrefs.portraitVideoRotationDegrees),
                    videoScale = GeneralPrefs.videoScale,
                    containerWidth = width.toFloat(),
                    containerHeight = height.toFloat(),
                )

            if (fix == null) {
                Timber.i("Portrait rotation fix: not applied for ${videoW}x$videoH (formatRotation=$formatRotation)")
                resetRotation()
                return
            }

            Timber.i(
                "Portrait rotation fix: applying ${fix.rotation}° rotation, scale=${fix.scale} " +
                    "(container ${width}x$height)",
            )

            rotation = fix.rotation
            scaleX = fix.scale
            scaleY = fix.scale
        }

        private fun resetRotation() {
            rotation = 0f
            scaleX = 1f
            scaleY = 1f
        }

        /**
         * Quarter-turn rotated video arrives with a rotate-90/270 buffer transform,
         * which some hardware composers mishandle on their overlay planes: the TV
         * shows the picture sideways and stretched while screenshots, which are
         * GPU composed, look correct. A TextureView surface is GPU composed and
         * Media3 applies the rotation itself, so rotated videos use it while
         * everything else stays on the cheaper SurfaceView path.
         */
        private fun applySurfaceForRotation(formatRotation: Int?) {
            val wantTexture =
                GeneralPrefs.fixSidewaysPortraitVideos && (formatRotation == 90 || formatRotation == 270)
            if (wantTexture == usingTextureSurface) return
            usingTextureSurface = wantTexture
            if (wantTexture) {
                Timber.i("Using TextureView surface for rotated video (rotation=$formatRotation)")
                textureView.visibility = View.VISIBLE
                surfaceView.visibility = View.GONE
                exoPlayer.setVideoTextureView(textureView)
            } else {
                Timber.i("Using SurfaceView surface")
                surfaceView.visibility = View.VISIBLE
                textureView.visibility = View.GONE
                exoPlayer.setVideoSurfaceView(surfaceView)
            }
        }

        private fun emitTrackMetadata() {
            val extractedMetadata = extractVideoMetadataFromTracks(exoPlayer.currentTracks)
            listener?.onVideoMetadataExtracted(extractedMetadata)
        }

        private fun seek(backward: Boolean = false) {
            val interval = GeneralPrefs.seekInterval.toLong() * 1000
            val position = exoPlayer.currentPosition

            Timber.i("Seeking to $position/$interval (backward: $backward)")

            if (backward) {
                exoPlayer.seekTo(position - interval)
            } else {
                exoPlayer.seekTo(position + interval)
            }
        }

        private fun changeSpeed(increase: Boolean) {
            if (!canChangePlaybackSpeed) return
            if (!exoPlayer.playWhenReady || !exoPlayer.isPlaying) return // Must be playing a video
            if (exoPlayer.currentPosition <= CHANGE_PLAYBACK_START_END_DELAY) return // No speed change at the start of the video
            // No speed changes at the end of video
            if (exoPlayer.duration - exoPlayer.currentPosition <= CHANGE_PLAYBACK_START_END_DELAY) return

            canChangePlaybackSpeed = false
            postDelayed(canChangePlaybackSpeedRunnable, CHANGE_PLAYBACK_SPEED_DELAY)

            val currentSpeed = playbackSpeed
            var speedValues: Array<String>?
            var currentSpeedIdx: Int

            try {
                speedValues = resources.getStringArray(R.array.playback_speed_values)
                currentSpeedIdx = speedValues.indexOf(currentSpeed)
            } catch (ex: Exception) {
                // Track possible issues with playback speed values
                // Might be related to a certain language or locale?
                val (systemLocale, appLocale) = LocaleHelper.systemLanguageAndLocale(context)
                FirebaseHelper.crashlyticsLogKeys("current_system_locale", systemLocale)
                FirebaseHelper.crashlyticsLogKeys("current_app_locale", appLocale)
                FirebaseHelper.crashlyticsLogKeys("current_speed", currentSpeed)
                FirebaseHelper.crashlyticsException(ex)
                Timber.e(ex, "Exception while getting playback speed values")
                return
            }

            if (currentSpeedIdx == -1) {
                // No matching speed, likely a resource error or pref mismatch
                GeneralPrefs.playbackSpeed = "1" // Reset pref
                return
            }

            if (!increase && currentSpeedIdx == 0) return // we are at minimum speed already
            if (increase && currentSpeedIdx == speedValues.size - 1) return // we are at maximum speed already

            val newSpeed =
                if (increase) {
                    speedValues[currentSpeedIdx + 1]
                } else {
                    speedValues[currentSpeedIdx - 1]
                }

            playbackSpeed = newSpeed
            exoPlayer.setPlaybackSpeed(newSpeed.toFloat())
            GeneralPrefs.playbackSpeed = playbackSpeed

            setupAlmostFinishedRunnable()
            listener?.onVideoPlaybackSpeedChanged()
        }

        private fun cancelVolumeFade() {
            volumeHelper.cancel()
        }

        /**
         * A live stream has no end to schedule, and cutting it off mid-play is what fades the
         * screen to black and reloads the same URL. RTSP is included for the same reason.
         */
        private val isLiveStream: Boolean
            get() = state.isLive || state.type == AerialMediaSource.RTSP || exoPlayer.isCurrentMediaItemLive

        private fun setupAlmostFinishedRunnable() {
            removeCallbacks(almostFinishedRunnable)

            // Nothing to count down when there is no end position: a live stream would be cut off
            // mid-play, and media that reported no duration never had a reliable length to trust.
            // Either way the item is left playing, and STATE_ENDED advances it if the media ends.
            if (state.endPosition <= state.startPosition) {
                if (isLiveStream) {
                    Timber.i("Live stream, so no finish timer is scheduled")
                } else {
                    Timber.i("No known end position, so no finish timer is scheduled")
                }
                // With no finish timer, a frozen position is the only thing that can end the item.
                startStallWatchdog()
                return
            }

            // A known end is handled by the finish timer below, so progress is already expected.
            stopStallWatchdog()

            // Adjust the duration based on the playback speed
            // Take into account the current player position, speed changes, fade in/out

            // Basic duration and progress
            val duration = state.endPosition - state.startPosition

            val loopDuration =
                if (exoPlayer.duration != androidx.media3.common.C.TIME_UNSET && exoPlayer.duration > 0) {
                    state.loopCount * exoPlayer.duration
                } else {
                    0L
                }
            val progress = loopDuration + exoPlayer.currentPosition - state.startPosition
            // Progress is media time but the finish delay is wall-clock time, so the remaining
            // media time has to be converted at the current speed before the fade is removed.
            val speed = GeneralPrefs.playbackSpeed.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 1.0
            val delay =
                PlaybackTiming.finishDelayMs(
                    mediaRemainingMs = duration - progress,
                    speed = speed,
                    fadeOutMs = GeneralPrefs.mediaFadeOutDuration.toLong(),
                )

            Timber.i(
                "Duration: ${duration.milliseconds} (at 1x), Delay: ${delay.milliseconds} (at ${GeneralPrefs.playbackSpeed}x), Curr. position: ${progress.milliseconds}",
            )

            if (progressBar) {
                GlobalBus.post(
                    ProgressBarEvent(
                        ProgressState.START,
                        PlaybackTiming.mediaToWallClock(progress, speed),
                        PlaybackTiming.mediaToWallClock(duration, speed),
                    ),
                )
            }

            if (GeneralPrefs.loopUntilSkipped) {
                Timber.i("Looping until skipped, so no finish timer is scheduled")
            } else {
                Timber.i("Video will finish in: ${delay.milliseconds}")
                postDelayed(almostFinishedRunnable, delay)
            }
        }

        /**
         * Watches for playback that stops advancing while it is supposed to be playing, so an item
         * with no end position (live or unknown length) cannot sit on screen forever.
         */
        private fun startStallWatchdog() {
            if (stallWatchdogActive || isDestroyed) return
            stallWatchdogActive = true
            stallTracker.reset()
            lastStallSampleAt = SystemClock.elapsedRealtime()
            postDelayed(stallCheckRunnable, StallTracker.SAMPLE_INTERVAL_MS)
        }

        private fun stopStallWatchdog() {
            stallWatchdogActive = false
            stallTracker.reset()
            removeCallbacks(stallCheckRunnable)
        }

        private fun checkForStall() {
            if (!stallWatchdogActive || isDestroyed) return

            val playbackState = exoPlayer.playbackState
            if (!exoPlayer.playWhenReady || playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
                // Nothing is meant to be playing, so there is no progress to expect.
                stopStallWatchdog()
                return
            }

            val now = SystemClock.elapsedRealtime()
            val stalled = stallTracker.sample(exoPlayer.currentPosition, now - lastStallSampleAt)
            lastStallSampleAt = now

            if (stalled) {
                Timber.w(
                    "Playback has not advanced for ${StallTracker.DEFAULT_TIMEOUT_MS}ms, " +
                        "treating the item as stalled",
                )
                stopStallWatchdog()
                post(onErrorRunnable)
                return
            }

            postDelayed(stallCheckRunnable, StallTracker.SAMPLE_INTERVAL_MS)
        }

        /** Re-evaluates the finish timer, for example after the loop-until-skipped toggle changes. */
        fun refreshFinishTimer() {
            if (exoPlayer.playWhenReady) {
                setupAlmostFinishedRunnable()
            }
        }

        interface OnVideoPlayerEventListener {
            fun onVideoAlmostFinished()

            fun onVideoError()

            fun onVideoPrepared()

            fun onVideoPlaybackSpeedChanged()

            fun onVideoMetadataExtracted(metadata: ExtractedVideoMetadata)
        }

        companion object {
            const val CHANGE_PLAYBACK_SPEED_DELAY: Long = 2000
            const val CHANGE_PLAYBACK_START_END_DELAY: Long = 4000
        }
    }

data class VideoState(
    var ready: Boolean = false,
    var type: AerialMediaSource = AerialMediaSource.UNKNOWN,
    var isLive: Boolean = false,
    var prepared: Boolean = false,
    var loopCount: Int = 0,
    var startPosition: Long = 0L,
    var endPosition: Long = 0L,
)
