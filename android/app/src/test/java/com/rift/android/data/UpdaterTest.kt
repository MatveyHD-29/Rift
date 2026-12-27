package com.rift.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {

    @Test
    fun compareSemverStandardAndEdgeCases() {
        assertTrue(Updater.compareSemver("1.0.0.10", "1.0.0.11") < 0)
        assertTrue(Updater.compareSemver("1.0.0.11", "1.0.0.10") > 0)
        assertEquals(0, Updater.compareSemver("1.0.0.11", "v1.0.0.11"))
        assertEquals(0, Updater.compareSemver("1.0.0.11", "V1.0.0.11"))
        assertTrue("Uppercase V prefix must compare properly", Updater.compareSemver("V1.0.0.11", "1.0.0.10") > 0)
        assertTrue("Pre-release must be less than stable", Updater.compareSemver("1.0.0-beta", "1.0.0") < 0)
        assertTrue("Stable must be greater than pre-release", Updater.compareSemver("1.0.0", "1.0.0-beta") > 0)
        assertTrue("Build metadata must be ignored", Updater.compareSemver("1.0.1+2026", "1.0.0") > 0)
        assertEquals(0, Updater.compareSemver("1.0.1+build1", "1.0.1+build2"))
    }
}
