package com.neilturner.aerialviews.utils

/**
 * Minimal semantic version used to compare the installed build against a GitHub release tag.
 *
 * Parsing is deliberately strict: anything that does not parse returns null so an unrecognised
 * tag can never be mistaken for an update.
 */
data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        major.compareTo(other.major).let { if (it != 0) return it }
        minor.compareTo(other.minor).let { if (it != 0) return it }
        patch.compareTo(other.patch).let { if (it != 0) return it }

        // A version without a pre-release identifier outranks one with it
        if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0
        if (preRelease.isEmpty()) return 1
        if (other.preRelease.isEmpty()) return -1

        for (index in 0 until minOf(preRelease.size, other.preRelease.size)) {
            val result = compareIdentifiers(preRelease[index], other.preRelease[index])
            if (result != 0) return result
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }

    companion object {
        fun parse(raw: String): SemanticVersion? {
            val text = raw.trim().removePrefix("v").removePrefix("V")
            if (text.isEmpty()) return null

            // Build metadata is not used for ordering
            val withoutBuild = text.substringBefore('+')
            val dashIndex = withoutBuild.indexOf('-')
            val core = if (dashIndex >= 0) withoutBuild.substring(0, dashIndex) else withoutBuild
            val preReleaseText = if (dashIndex >= 0) withoutBuild.substring(dashIndex + 1) else ""

            val components = core.split('.')
            if (components.size > 3) return null

            val numbers = components.map { it.toIntOrNull() ?: return null }
            if (numbers.any { it < 0 }) return null

            val identifiers =
                if (dashIndex < 0) {
                    emptyList()
                } else {
                    preReleaseText.split('.', '-').also { parts ->
                        if (parts.any { it.isEmpty() || !it.all(Char::isLetterOrDigit) }) return null
                    }
                }

            return SemanticVersion(
                major = numbers[0],
                minor = numbers.getOrElse(1) { 0 },
                patch = numbers.getOrElse(2) { 0 },
                preRelease = identifiers,
            )
        }

        private fun compareIdentifiers(
            left: String,
            right: String,
        ): Int {
            val leftNumber = left.toIntOrNull()
            val rightNumber = right.toIntOrNull()
            return when {
                leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                leftNumber != null -> -1
                rightNumber != null -> 1
                else -> left.compareTo(right)
            }
        }
    }
}
