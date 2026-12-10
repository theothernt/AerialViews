package com.neilturner.aerialviews.data.screensaver

/**
 * An in-memory settings store shared by the fake device and the fake transport, so a write made
 * through the transport is visible to the read-back the writer performs.
 */
internal class FakeSettingsStore {
    private val secure = mutableMapOf<String, String>()
    private val system = mutableMapOf<String, String>()

    fun secure(key: String): String? = secure[key]

    fun system(key: String): String? = system[key]

    fun putSecure(
        key: String,
        value: String?,
    ) {
        if (value == null) secure.remove(key) else secure[key] = value
    }

    fun putSystem(
        key: String,
        value: String?,
    ) {
        if (value == null) system.remove(key) else system[key] = value
    }
}

internal class FakeScreensaverDevice(
    private val store: FakeSettingsStore = FakeSettingsStore(),
    var installed: Set<DreamComponent> = emptySet(),
) : ScreensaverDevice {
    override fun activeDreamComponents(): List<DreamComponent> = parseDreamComponents(rawSettings().components)

    override fun enabledDreamComponents(): Set<DreamComponent> = installed

    override fun isScreensaverEnabled(): Boolean = rawSettings().enabled?.toIntOrNull()?.let { it != 0 } ?: false

    override fun screensaverTimeoutMillis(): Int? = rawSettings().timeout?.toIntOrNull()?.takeIf { it > 0 }

    override fun rawSettings(): ScreensaverSnapshot =
        ScreensaverSnapshot(
            components = store.secure(SCREENSAVER_COMPONENTS_SETTING),
            enabled = store.secure(SCREENSAVER_ENABLED_SETTING),
            timeout = store.system(SCREENSAVER_TIMEOUT_SETTING),
        )
}

internal class FakeSettingsTransport(
    private val store: FakeSettingsStore,
) : SettingsTransport {
    /** When false the write is recorded but not applied, which is how a silent no-op is simulated. */
    var applyWrites: Boolean = true

    var failure: Exception? = null

    val writes = mutableListOf<Triple<String, String, String?>>()

    override suspend fun writeSecure(
        key: String,
        value: String?,
    ) {
        record("secure", key, value)
    }

    override suspend fun writeSystem(
        key: String,
        value: String?,
    ) {
        record("system", key, value)
    }

    private fun record(
        namespace: String,
        key: String,
        value: String?,
    ) {
        writes += Triple(namespace, key, value)
        failure?.let { throw it }
        if (!applyWrites) return
        if (namespace == "secure") store.putSecure(key, value) else store.putSystem(key, value)
    }
}

internal class FakeSettingsWriteCapability(
    var canWrite: Boolean = false,
) : SettingsWriteCapability {
    override fun canWriteDirectly(): Boolean = canWrite
}

internal class FakeScreensaverSnapshotStore : ScreensaverSnapshotStore {
    var stored: StoredScreensaverSnapshot? = null
    var clearCount = 0

    override fun read(): StoredScreensaverSnapshot? = stored

    override fun write(entry: StoredScreensaverSnapshot) {
        stored = entry
    }

    override fun clear() {
        stored = null
        clearCount++
    }
}
