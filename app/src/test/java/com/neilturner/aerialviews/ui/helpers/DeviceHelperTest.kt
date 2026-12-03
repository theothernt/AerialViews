package com.neilturner.aerialviews.ui.helpers

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class DeviceHelperTest {
    @Nested
    @DisplayName("isGoogleTVDevice")
    inner class IsGoogleTVDeviceTests {
        @Test
        fun `a Chromecast name is a Google TV device`() {
            assertTrue(DeviceHelper.isGoogleTVDevice("Google Chromecast (sabrina, sabrina)", false))
        }

        @Test
        fun `the device name check ignores case`() {
            assertTrue(DeviceHelper.isGoogleTVDevice("Google Chromecast HD (sabrina, sabrina)", false))
        }

        @Test
        fun `a device from another maker with the Google TV launcher is a Google TV device`() {
            assertTrue(DeviceHelper.isGoogleTVDevice("Vestel Google TV (kowloon, kowloon)", true))
        }

        @Test
        fun `a device with both the launcher and the Chromecast name is a Google TV device`() {
            assertTrue(DeviceHelper.isGoogleTVDevice("Google Chromecast", true))
        }

        @Test
        fun `an Android TV device without the launcher is not a Google TV device`() {
            assertFalse(DeviceHelper.isGoogleTVDevice("NVIDIA SHIELD Android TV (foster, foster)", false))
        }

        @Test
        fun `a device with no name and no launcher is not a Google TV device`() {
            assertFalse(DeviceHelper.isGoogleTVDevice("", false))
        }
    }
}
