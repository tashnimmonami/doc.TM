package org.doctm

import org.doctm.processing.Pixels
import org.doctm.processing.ScanCorners
import org.doctm.processing.ScanPoint
import org.doctm.processing.ScanStability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanGeometryTest {
    @Test fun cornersRejectCrossingAndClampToImage() {
        val corners = ScanCorners.Full.move(0, ScanPoint(.17f, .1f))
        assertTrue(corners.valid)
        assertEquals(corners, corners.move(0, ScanPoint(.95f, .95f)))
        assertEquals(ScanCorners.Full, corners.move(0, ScanPoint(-.5f, -.5f)))
        assertEquals(Pixels(900, 600), ScanCorners.Full.dimensions(Pixels(900, 600)))
    }

    @Test fun automaticCaptureRequiresSustainedEdgesAndResetsOnDriftOrLoss() {
        val first = ScanCorners.Full
        val tracking = ScanStability()
        for (time in 0L..800L step 100) assertFalse(tracking.stable(first, time))
        assertTrue(tracking.stable(first, 900))
        assertFalse(tracking.stable(null, 1000))
        assertFalse(tracking.stable(first, 1100))
        val shifted = first.move(0, ScanPoint(.08f, 0f))
        for (time in 1200L..2000L step 100) assertFalse(tracking.stable(shifted, time))
        assertTrue(tracking.stable(shifted, 2100))
        assertFalse(tracking.stable(shifted, 2900))
    }
}
