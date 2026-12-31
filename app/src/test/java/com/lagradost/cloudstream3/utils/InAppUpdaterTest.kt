package com.lagradost.cloudstream3.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class InAppUpdaterTest {
    private val built = Instant.parse("2026-12-31T11:00:00Z").toEpochMilli()

    @Test
    fun `an older release is not an update`() {
        assertFalse(InAppUpdater.isNewerThan("2026-12-24T06:01:27Z", built))
    }

    @Test
    fun `a newer release is an update`() {
        assertTrue(InAppUpdater.isNewerThan("2027-01-02T06:01:27Z", built))
    }

    @Test
    fun `without a date it stays an update`() {
        assertTrue(InAppUpdater.isNewerThan(null, built))
        assertTrue(InAppUpdater.isNewerThan("?", built))
    }
}