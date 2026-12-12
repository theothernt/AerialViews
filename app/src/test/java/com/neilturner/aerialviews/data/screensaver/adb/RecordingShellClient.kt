package com.neilturner.aerialviews.data.screensaver.adb

internal class RecordingShellClient(
    private val output: String = "",
    private val failure: Exception? = null,
) : AdbShellClient {
    val commands = mutableListOf<String>()

    override suspend fun run(command: String): String {
        commands += command
        failure?.let { throw it }
        return output
    }
}
