package com.neilturner.aerialviews.data.screensaver

/**
 * The identity of a screensaver component: the package that provides it and the class implementing
 * the dream service.
 *
 * A plain data class rather than `android.content.ComponentName` so the write and validation paths
 * can be unit tested on the JVM, where framework classes are not mocked.
 */
data class DreamComponent(
    val packageName: String,
    val className: String,
) {
    /**
     * The `package/class` form used by `screensaver_components`.
     *
     * Always fully qualified, even if [className] was stored relative. The platform expands a
     * leading dot when it reads the setting back, so writing a relative name would leave this
     * component failing to compare equal to its own read-back value.
     */
    fun flatten(): String {
        val qualified = if (className.startsWith('.')) packageName + className else className
        return "$packageName/$qualified"
    }

    companion object {
        /**
         * Parses the flattened form, returning null for anything unrecognisable.
         *
         * Accepts a relative class name (`com.example/.Dream`), which Android also accepts when the
         * setting is read back. Rejecting those would reject a value the platform itself considers
         * valid.
         */
        fun parse(flattened: String): DreamComponent? {
            val separator = flattened.indexOf('/')
            if (separator <= 0 || separator == flattened.lastIndex) return null

            val packageName = flattened.substring(0, separator)
            val rawClassName = flattened.substring(separator + 1)
            val className =
                if (rawClassName.startsWith('.')) packageName + rawClassName else rawClassName

            if (packageName.isBlank() || className.isBlank()) return null
            return DreamComponent(packageName, className)
        }
    }
}
