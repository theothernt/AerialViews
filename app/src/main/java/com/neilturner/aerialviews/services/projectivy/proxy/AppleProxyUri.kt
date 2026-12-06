package com.neilturner.aerialviews.services.projectivy.proxy

import android.net.Uri
import com.neilturner.aerialviews.BuildConfig
import okhttp3.HttpUrl
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

object AppleProxyUri {
    const val AUTHORITY = "${BuildConfig.APPLICATION_ID}.appleproxy"
    const val UPSTREAM_HOST = "sylvan.apple.com"

    private const val UPSTREAM_SCHEME = "https"
    private const val UPSTREAM_DEFAULT_PORT = 443
    private const val PROXY_SCHEME = "content"
    private const val REQUIRED_FIRST_SEGMENT = "itunes-assets"
    private const val REQUIRED_EXTENSION = "mov"

    fun toProxyUri(
        url: String,
        authority: String = AUTHORITY,
    ): String? {
        if (url.isBlank() || !isValidAuthority(authority)) return null
        val parsed = parseUri(url) ?: return null
        if (parsed.isOpaque) return null
        if (parsed.scheme != UPSTREAM_SCHEME) return null
        if (parsed.rawUserInfo != null) return null
        if (parsed.host != UPSTREAM_HOST) return null
        if (parsed.port != -1 && parsed.port != UPSTREAM_DEFAULT_PORT) return null
        if (parsed.rawAuthority != UPSTREAM_HOST && parsed.rawAuthority != "$UPSTREAM_HOST:$UPSTREAM_DEFAULT_PORT") {
            return null
        }
        if (parsed.rawQuery != null || parsed.rawFragment != null) return null

        val segments = validateRawPath(parsed.rawPath) ?: return null
        val upstreamUrl = buildUpstreamHttpUrl(segments)
        return "$PROXY_SCHEME://$authority${upstreamUrl.encodedPath}"
    }

    fun toProxyUri(
        url: HttpUrl,
        authority: String = AUTHORITY,
    ): String? = toProxyUri(url.toString(), authority)

    fun toUpstreamUrl(
        uri: String,
        expectedAuthority: String = AUTHORITY,
    ): HttpUrl? {
        if (uri.isBlank() || !isValidAuthority(expectedAuthority)) return null
        val parsed = parseUri(uri) ?: return null
        if (parsed.isOpaque) return null
        if (parsed.scheme != PROXY_SCHEME) return null
        if (parsed.rawAuthority != expectedAuthority) return null
        if (parsed.rawUserInfo != null || parsed.port != -1) return null
        if (parsed.rawQuery != null || parsed.rawFragment != null) return null

        val segments = validateRawPath(parsed.rawPath) ?: return null
        return buildUpstreamHttpUrl(segments)
    }

    fun toUpstreamUrl(
        uri: Uri,
        expectedAuthority: String = AUTHORITY,
    ): HttpUrl? = toUpstreamUrl(uri.toString(), expectedAuthority)

    private fun parseUri(raw: String): URI? =
        try {
            URI(raw)
        } catch (_: URISyntaxException) {
            null
        }

    private fun isValidAuthority(authority: String): Boolean =
        authority.isNotBlank() &&
            authority.none { c ->
                c == '/' || c == '?' || c == '#' || c == '@' || c == ':' || c.isWhitespace() || c.code < 0x20 || c.code == 0x7F
            }

    private fun validateRawPath(rawPath: String?): List<String>? {
        if (rawPath.isNullOrEmpty() || !rawPath.startsWith('/')) return null

        val rawSegments = rawPath.substring(1).split('/')
        if (rawSegments.size < 2) return null

        val decodedSegments = ArrayList<String>(rawSegments.size)
        for (rawSegment in rawSegments) {
            val decoded = percentDecode(rawSegment) ?: return null
            if (decoded.isEmpty() || decoded == "." || decoded == "..") return null
            if ('/' in decoded || '\\' in decoded) return null
            if (decoded.any { it.code < 0x20 || it.code == 0x7F }) return null
            decodedSegments.add(decoded)
        }

        if (decodedSegments.first() != REQUIRED_FIRST_SEGMENT) return null

        val lastSegment = decodedSegments.last()
        val dotIndex = lastSegment.lastIndexOf('.')
        if (dotIndex <= 0) return null
        val extension = lastSegment.substring(dotIndex + 1)
        if (!extension.equals(REQUIRED_EXTENSION, ignoreCase = true)) return null

        return decodedSegments
    }

    private fun buildUpstreamHttpUrl(segments: List<String>): HttpUrl =
        HttpUrl
            .Builder()
            .scheme(UPSTREAM_SCHEME)
            .host(UPSTREAM_HOST)
            .apply {
                segments.forEach(::addPathSegment)
            }.build()

    private fun percentDecode(raw: String): String? {
        if ('%' !in raw) return raw
        val out = ByteArrayOutputStream(raw.length)
        var i = 0
        var literalStart = 0
        while (i < raw.length) {
            if (raw[i] == '%') {
                if (i > literalStart) {
                    out.write(raw.substring(literalStart, i).toByteArray(Charsets.UTF_8))
                }
                if (i + 2 >= raw.length) return null
                val hi = raw[i + 1].digitToIntOrNull(16) ?: return null
                val lo = raw[i + 2].digitToIntOrNull(16) ?: return null
                out.write((hi shl 4) or lo)
                i += 3
                literalStart = i
            } else {
                i++
            }
        }
        if (i > literalStart) {
            out.write(raw.substring(literalStart, i).toByteArray(Charsets.UTF_8))
        }
        return try {
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(out.toByteArray()))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }
}
