package com.neilturner.aerialviews.services.sonos

import android.graphics.Bitmap
import com.neilturner.aerialviews.services.MusicEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.kosert.flowbus.GlobalBus
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

// Polls a Sonos speaker on the local network and broadcasts the current
// track (including album art) as a MusicEvent, like NowPlayingService does
class SonosService(
    private val ip: String,
    pollIntervalSeconds: Int,
) {
    private val pollInterval = pollIntervalSeconds.coerceAtLeast(1).seconds
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Whether anything was posted yet. GlobalBus retains the last MusicEvent, so the first poll
    // must always post - otherwise a track from a previous screensaver session stays on screen
    // when playback is already paused at startup.
    private var hasPosted = false

    @Volatile private var stopped = false
    private var lastTrack: SonosClient.Track? = null
    private var lastAlbumArt: Bitmap? = null
    private var albumArtAttempts = 0

    fun start() {
        Timber.i("SonosService starting, ip=$ip interval=$pollInterval")
        scope.launch {
            while (isActive) {
                poll()
                delay(pollInterval)
            }
        }
    }

    fun stop() {
        Timber.i("SonosService stopping")
        stopped = true
        scope.cancel()
        // Don't leave the last track retained on the bus for the next session
        if (lastTrack != null) GlobalBus.post(MusicEvent())
    }

    private fun poll() {
        val track =
            try {
                val state = SonosClient.transportState(ip)
                if (state == SonosClient.STATE_PLAYING) {
                    SonosClient.currentTrack(ip)
                } else {
                    Timber.i("SonosService: not playing (state=$state)")
                    null
                }
            } catch (e: Exception) {
                Timber.w("SonosService fetch error: ${e.message}")
                null
            }

        if (hasPosted && track == lastTrack) {
            // Same track, but the album art failed to load (common right after a crossfade, when
            // the speaker hasn't got the new art yet): try again on the next few polls
            if (track != null && lastAlbumArt == null && shouldRetryAlbumArt(track)) {
                loadAlbumArt(track)?.let { art ->
                    lastAlbumArt = art
                    post(track, art)
                }
            }
            return
        }

        lastTrack = track
        lastAlbumArt = null
        albumArtAttempts = 0
        if (track != null) lastAlbumArt = loadAlbumArt(track)
        post(track, lastAlbumArt)
    }

    private fun shouldRetryAlbumArt(track: SonosClient.Track): Boolean =
        track.albumArtUri.isNotBlank() && albumArtAttempts < MAX_ALBUM_ART_ATTEMPTS

    private fun loadAlbumArt(track: SonosClient.Track): Bitmap? {
        if (track.albumArtUri.isBlank()) return null
        albumArtAttempts++
        val art = SonosClient.fetchAlbumArt(track.albumArtUri)
        if (art == null) {
            Timber.i("SonosService: album art not available (attempt $albumArtAttempts/$MAX_ALBUM_ART_ATTEMPTS)")
        }
        return art
    }

    private fun post(
        track: SonosClient.Track?,
        albumArt: Bitmap?,
    ) {
        val event =
            track?.let {
                MusicEvent(artist = it.artist, song = it.title, albumArt = albumArt, showArtPlaceholder = true)
            } ?: MusicEvent()

        // A poll blocked on network I/O can finish after stop(); it must not re-post a track
        if (stopped) return
        Timber.i("SonosService posting: artist='${event.artist}' song='${event.song}' albumArt=${event.albumArt != null}")
        hasPosted = true
        GlobalBus.post(event)
    }

    private companion object {
        // Initial attempt plus retries on the following polls
        const val MAX_ALBUM_ART_ATTEMPTS = 4
    }
}
