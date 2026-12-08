package com.neilturner.aerialviews.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class SemanticVersionTest {
    @Test
    fun `parses a plain version`() {
        assertEquals(SemanticVersion(1, 9, 1), SemanticVersion.parse("1.9.1"))
    }

    @Test
    fun `parses a version with a v prefix`() {
        assertEquals(SemanticVersion(1, 9, 1), SemanticVersion.parse("v1.9.1"))
        assertEquals(SemanticVersion(1, 9, 1), SemanticVersion.parse("V1.9.1"))
    }

    @Test
    fun `missing components default to zero`() {
        assertEquals(SemanticVersion(1, 9, 0), SemanticVersion.parse("1.9"))
        assertEquals(SemanticVersion(1, 0, 0), SemanticVersion.parse("1"))
    }

    @Test
    fun `parses a pre-release`() {
        assertEquals(SemanticVersion(1, 9, 1, listOf("beta1")), SemanticVersion.parse("1.9.1-beta1"))
        assertEquals(SemanticVersion(1, 9, 1, listOf("rc", "1")), SemanticVersion.parse("1.9.1-rc.1"))
    }

    @Test
    fun `build metadata is ignored`() {
        assertEquals(SemanticVersion(1, 9, 1), SemanticVersion.parse("1.9.1+build7"))
    }

    @Test
    fun `orders by each numeric component`() {
        assertTrue(SemanticVersion.parse("1.9.1")!! > SemanticVersion.parse("1.9.0")!!)
        assertTrue(SemanticVersion.parse("1.10.0")!! > SemanticVersion.parse("1.9.9")!!)
        assertTrue(SemanticVersion.parse("2.0.0")!! > SemanticVersion.parse("1.99.99")!!)
    }

    @Test
    fun `a release outranks its pre-releases`() {
        assertTrue(SemanticVersion.parse("1.9.1")!! > SemanticVersion.parse("1.9.1-beta1")!!)
        assertTrue(SemanticVersion.parse("1.9.1-beta1")!! < SemanticVersion.parse("1.9.1")!!)
    }

    @Test
    fun `numeric pre-release identifiers compare numerically`() {
        assertTrue(SemanticVersion.parse("1.9.1-rc.10")!! > SemanticVersion.parse("1.9.1-rc.9")!!)
        assertTrue(SemanticVersion.parse("1.9.1-rc.2")!! > SemanticVersion.parse("1.9.1-rc.1")!!)
    }

    @Test
    fun `alphanumeric pre-release identifiers compare lexically`() {
        assertTrue(SemanticVersion.parse("1.9.1-beta2")!! > SemanticVersion.parse("1.9.1-beta1")!!)
        assertTrue(SemanticVersion.parse("1.9.1-beta9")!! > SemanticVersion.parse("1.9.1-beta10")!!)
    }

    @Test
    fun `numeric identifiers rank below alphanumeric ones`() {
        assertTrue(SemanticVersion.parse("1.9.1-1")!! < SemanticVersion.parse("1.9.1-beta")!!)
    }

    @Test
    fun `a longer pre-release outranks a shorter prefix`() {
        assertTrue(SemanticVersion.parse("1.9.1-beta.1")!! > SemanticVersion.parse("1.9.1-beta")!!)
    }

    @Test
    fun `equal versions compare as equal`() {
        assertEquals(0, SemanticVersion.parse("1.9.1")!!.compareTo(SemanticVersion.parse("v1.9.1+build")!!))
    }

    @Test
    fun `unparseable versions are rejected`() {
        assertNull(SemanticVersion.parse(""))
        assertNull(SemanticVersion.parse("nightly"))
        assertNull(SemanticVersion.parse("1.9.1.2"))
        assertNull(SemanticVersion.parse("1.9.1-"))
        assertNull(SemanticVersion.parse("1.9.x"))
        assertNull(SemanticVersion.parse("1..1"))
    }
}
