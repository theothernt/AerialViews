package com.neilturner.aerialviews.data.screensaver

import com.neilturner.aerialviews.data.screensaver.adb.AdbAccessManager
import com.neilturner.aerialviews.data.screensaver.adb.AdbAccessResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class FakeAdbAccessManager(
    var result: AdbAccessResult = AdbAccessResult.Granted,
    var grantResult: Boolean = true,
) : AdbAccessManager {
    private val mutableAccessState = MutableStateFlow<AdbAccessResult?>(null)

    override val accessState: StateFlow<AdbAccessResult?> = mutableAccessState.asStateFlow()

    var requestCount = 0
    var grantCount = 0

    override suspend fun requestAccess(timeoutMillis: Long): AdbAccessResult {
        requestCount++
        mutableAccessState.value = result
        return result
    }

    override suspend fun grantPermissions(): Boolean {
        grantCount++
        return grantResult
    }
}
