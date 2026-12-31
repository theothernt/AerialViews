package com.neilturner.aerialviews.ui.core

import android.content.Context
import com.neilturner.aerialviews.data.storage.FileHelper
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.enums.AerialMediaType
import com.neilturner.aerialviews.models.enums.DateType
import com.neilturner.aerialviews.models.enums.LocationType
import com.neilturner.aerialviews.models.enums.MetadataType
import com.neilturner.aerialviews.models.videos.AerialMedia
import com.neilturner.aerialviews.ui.helpers.BitmapHelper
import com.neilturner.aerialviews.ui.helpers.DateHelper
import com.neilturner.aerialviews.ui.helpers.GeocoderHelper
import com.neilturner.aerialviews.utils.filenameWithoutExtension
import java.util.Locale

internal class MetadataResolver(
    private val geocoderHelper: GeocoderHelper = GeocoderHelper,
    private val lookupAlbum: suspend (AerialMedia) -> String? = { null },
) {
    data class ResolvedMetadata(
        val text: String,
        val poi: Map<Int, String>,
        val metadataType: MetadataType,
    )

    data class Preferences(
        val videoSelection: String,
        val videoFolderDepth: Int,
        val videoLocationType: LocationType,
        val photoSelection: String,
        val photoFolderDepth: Int,
        val photoLocationType: LocationType,
        val photoDateType: DateType,
        val photoDateCustom: String,
        val combinePhotoFields: Boolean = false,
    )

    suspend fun resolve(
        context: Context,
        media: AerialMedia,
        preferences: Preferences,
    ): ResolvedMetadata =
        if (media.type == AerialMediaType.IMAGE) {
            resolvePhoto(context, media, preferences)
        } else {
            resolveVideo(context, media, preferences)
        }

    private suspend fun resolveVideo(
        context: Context,
        media: AerialMedia,
        preferences: Preferences,
    ): ResolvedMetadata {
        val selection = parseSelection(preferences.videoSelection)

        for (entry in selection) {
            when (entry) {
                "POI" -> {
                    if (hasUsablePoi(media)) {
                        return ResolvedMetadata(
                            text = media.metadata.shortDescription,
                            poi = media.metadata.pointsOfInterest,
                            metadataType = MetadataType.DYNAMIC,
                        )
                    }
                }

                "DESC" -> {
                    media.metadata.shortDescription
                        .trim()
                        .takeIf { it.isNotBlank() }
                        ?.let {
                            return ResolvedMetadata(
                                text = it,
                                poi = emptyMap(),
                                metadataType = MetadataType.STATIC,
                            )
                        }
                }

                "TITLE" -> {
                    media.metadata.title
                        .trim()
                        .takeIf { it.isNotBlank() && supportsEmbeddedVideoFileMetadata(media) }
                        ?.let {
                            return ResolvedMetadata(
                                text = it,
                                poi = emptyMap(),
                                metadataType = MetadataType.STATIC,
                            )
                        }
                }

                else -> {
                    val common = resolveSharedMetadata(context, media, entry, preferences)
                    if (common != null) {
                        return common
                    }
                }
            }
        }

        return ResolvedMetadata(
            text = "",
            poi = emptyMap(),
            metadataType = MetadataType.STATIC,
        )
    }

    private suspend fun resolvePhoto(
        context: Context,
        media: AerialMedia,
        preferences: Preferences,
    ): ResolvedMetadata {
        val selection = parseSelection(preferences.photoSelection)
        if (preferences.combinePhotoFields) {
            val fields = mutableListOf<String>()
            for (entry in selection) {
                val text = resolveSharedMetadata(context, media, entry, preferences)?.text?.trim().orEmpty()
                if (text.isBlank()) continue
                fields.add(text)
            }
            return ResolvedMetadata(fields.joinToString(" · "), emptyMap(), MetadataType.STATIC)
        }

        for (entry in selection) {
            when (entry) {
                else -> {
                    val common = resolveSharedMetadata(context, media, entry, preferences)
                    if (common != null) {
                        return common
                    }
                }
            }
        }

        return ResolvedMetadata(
            text = "",
            poi = emptyMap(),
            metadataType = MetadataType.STATIC,
        )
    }

    private suspend fun resolveSharedMetadata(
        context: Context,
        media: AerialMedia,
        entry: String,
        preferences: Preferences,
    ): ResolvedMetadata? {
        val locationType = if (media.type == AerialMediaType.IMAGE) preferences.photoLocationType else preferences.videoLocationType
        val folderDepth = if (media.type == AerialMediaType.IMAGE) preferences.photoFolderDepth else preferences.videoFolderDepth

        return when (entry) {
            "LOCATION" -> {
                when (val location = resolveMediaLocation(context, media, locationType)) {
                    is MediaLocationResolution.Resolved -> {
                        ResolvedMetadata(
                            text = location.text,
                            poi = emptyMap(),
                            metadataType = MetadataType.STATIC,
                        )
                    }

                    MediaLocationResolution.StopWithBlank -> {
                        ResolvedMetadata(
                            text = "",
                            poi = emptyMap(),
                            metadataType = MetadataType.STATIC,
                        )
                    }

                    is MediaLocationResolution.ContinueFallback -> {
                        null
                    }
                }
            }

            "DATE_TAKEN" -> {
                val exifDate = media.metadata.exif.date
                if (!exifDate.isNullOrBlank()) {
                    val formatted =
                        DateHelper.formatExifDate(
                            date = exifDate,
                            offset = media.metadata.exif.offset,
                            type = preferences.photoDateType,
                            custom = preferences.photoDateCustom,
                        )
                    if (!formatted.isNullOrBlank()) {
                        ResolvedMetadata(
                            text = formatted,
                            poi = emptyMap(),
                            metadataType = MetadataType.STATIC,
                        )
                    } else {
                        null
                    }
                } else {
                    null
                }
            }

            "DESCRIPTION" -> {
                media.metadata.exif.description
                    ?.trim()
                    // Checked here too, as Immich passes the text of the camera on
                    ?.takeIf { it.isNotBlank() && !BitmapHelper.isCameraDefaultDescription(it) }
                    ?.let {
                        ResolvedMetadata(
                            text = it,
                            poi = emptyMap(),
                            metadataType = MetadataType.STATIC,
                        )
                    }
            }

            "ALBUM_NAME" -> {
                if (media.source == AerialMediaSource.IMMICH && media.metadata.albumName.isBlank()) {
                    lookupAlbum(media)?.let { media.metadata.albumName = it }
                }
                media.metadata.albumName
                    .trim()
                    .takeIf {
                        it.isNotBlank() &&
                            (
                                (media.source == AerialMediaSource.IMMICH) ||
                                    (media.source == AerialMediaSource.NCMEMORIES)
                            )
                    }?.let {
                        ResolvedMetadata(
                            text = it,
                            poi = emptyMap(),
                            metadataType = MetadataType.STATIC,
                        )
                    }
            }

            "FILENAME" -> {
                when (media.source) {
                    AerialMediaSource.WEBDAV -> {
                        media.metadata.title
                            .takeIf { it.isNotBlank() }
                            ?: media.uri.filenameWithoutExtension
                    }

                    AerialMediaSource.NCMEMORIES -> {
                        // original filename is stored in short description, not URI
                        FileHelper.extractFilenameFromPath(media.metadata.shortDescription)
                    }

                    else -> {
                        media.uri.filenameWithoutExtension
                    }
                }.trim()
                    .takeIf { it.isNotBlank() }
                    ?.let {
                        ResolvedMetadata(
                            text = it,
                            poi = emptyMap(),
                            metadataType = MetadataType.STATIC,
                        )
                    }
            }

            "FOLDER_FILENAME" -> {
                when (media.source) {
                    AerialMediaSource.NCMEMORIES -> {
                        // original folder and filename are stored in short description, not URI
                        FileHelper.formatFolderAndFilenameFromPath(
                            media.metadata.shortDescription,
                            includeFilename = true,
                            pathDepth = folderDepth,
                        )
                    }

                    else -> {
                        FileHelper.formatFolderAndFilenameFromUri(
                            media.uri,
                            includeFilename = true,
                            pathDepth = folderDepth,
                        )
                    }
                }.trim()
                    .takeIf { it.isNotBlank() }
                    ?.let {
                        ResolvedMetadata(
                            text = it,
                            poi = emptyMap(),
                            metadataType = MetadataType.STATIC,
                        )
                    }
            }

            "FOLDER_ONLY" -> {
                when (media.source) {
                    AerialMediaSource.NCMEMORIES -> {
                        // original folder is stored in short description, not URI
                        FileHelper.formatFolderAndFilenameFromPath(
                            media.metadata.shortDescription,
                            includeFilename = false,
                            pathDepth = folderDepth,
                        )
                    }

                    else -> {
                        FileHelper.formatFolderAndFilenameFromUri(
                            media.uri,
                            includeFilename = false,
                            pathDepth = folderDepth,
                        )
                    }
                }.trim()
                    .takeIf { it.isNotBlank() }
                    ?.let {
                        ResolvedMetadata(
                            text = it,
                            poi = emptyMap(),
                            metadataType = MetadataType.STATIC,
                        )
                    }
            }

            else -> {
                null
            }
        }
    }

    private suspend fun resolveMediaLocation(
        context: Context,
        media: AerialMedia,
        locationType: LocationType,
    ): MediaLocationResolution {
        val modelLocation =
            GeocoderHelper.GeocodedLocation(
                city = media.metadata.exif.city,
                state = media.metadata.exif.state,
                country = media.metadata.exif.country,
            )

        val fromModel = formatLocation(modelLocation, locationType)
        if (!fromModel.isNullOrBlank()) {
            return MediaLocationResolution.Resolved(fromModel)
        }

        val latitude = media.metadata.exif.latitude
        val longitude = media.metadata.exif.longitude
        if (latitude == null || longitude == null) {
            return MediaLocationResolution.ContinueFallback
        }

        val location = geocoderHelper.reverseGeocode(context, latitude, longitude) ?: return MediaLocationResolution.StopWithBlank
        val formatted = formatLocation(location, locationType)

        return if (formatted.isNullOrBlank()) {
            MediaLocationResolution.StopWithBlank
        } else {
            MediaLocationResolution.Resolved(formatted)
        }
    }

    private fun formatLocation(
        location: GeocoderHelper.GeocodedLocation,
        locationType: LocationType,
    ): String? {
        val city = location.city?.takeIf { it.isNotBlank() }
        val state = location.state?.takeIf { it.isNotBlank() }
        val country = location.country?.takeIf { it.isNotBlank() }

        return when (locationType) {
            LocationType.CITY -> {
                city ?: country
            }

            LocationType.CITY_STATE -> {
                if (!city.isNullOrBlank() && !state.isNullOrBlank()) {
                    "$city, $state"
                } else {
                    country
                }
            }

            LocationType.CITY_COUNTRY -> {
                if (!city.isNullOrBlank() && !country.isNullOrBlank()) {
                    "$city, $country"
                } else {
                    country
                }
            }

            LocationType.CITY_STATE_COUNTRY -> {
                if (!city.isNullOrBlank() && !state.isNullOrBlank() && !country.isNullOrBlank()) {
                    "$city, $state, $country"
                } else {
                    country
                }
            }

            LocationType.COUNTRY -> {
                country
            }
        }
    }

    private fun hasUsablePoi(media: AerialMedia): Boolean =
        media.metadata.pointsOfInterest.values
            .any { it.isNotBlank() }

    private fun parseSelection(value: String): List<String> =
        value
            .split(",")
            .map { it.trim().uppercase(Locale.ROOT) }
            .filter { it.isNotBlank() }

    private sealed class MediaLocationResolution {
        data object ContinueFallback : MediaLocationResolution()

        data object StopWithBlank : MediaLocationResolution()

        data class Resolved(
            val text: String,
        ) : MediaLocationResolution()
    }
}
