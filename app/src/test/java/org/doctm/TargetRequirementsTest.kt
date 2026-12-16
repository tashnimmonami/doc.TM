package org.doctm

import java.io.File
import org.doctm.processing.Failure
import org.doctm.processing.Options
import org.doctm.processing.OutputFormat
import org.doctm.processing.Pixels
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.ResizeMode
import org.doctm.processing.SizeTarget
import org.doctm.processing.checkWorkingSpace
import org.doctm.processing.outputDimensions
import org.doctm.ui.parseSizeTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TargetRequirementsTest {
    @Test fun validatesInclusiveByteLimitsAndUnits() {
        val target = parseSizeTarget("30", "40", 1000)
        target.validate()
        assertEquals(SizeTarget(30_000, 40_000), target)
        assertTrue(target.accepts(30_000))
        assertTrue(target.accepts(40_000))
        assertFalse(target.accepts(40_001))
        assertFalse(target.accepts(29_999))
        assertTrue(SizeTarget(400, 400).accepts(400))
        assertEquals(Failure.SIZE_RANGE, assertThrows(ProcessingFailure::class.java) { SizeTarget(12, 10).validate() }.reason)
        assertEquals(Failure.SIZE_RANGE, assertThrows(ProcessingFailure::class.java) {
            parseSizeTarget("", Long.MAX_VALUE.toString(), 1_000_000)
        }.reason)
    }

    @Test fun checksExactAspectAgainstPixelDimensions() {
        val source = Pixels(2020, 1580)
        val options = Options(OutputFormat.JPEG, resize = ResizeMode.WIDTH, width = 300, aspect = Pixels(3, 4))
        assertEquals(Pixels(300, 400), outputDimensions(source, options))
        assertEquals(Pixels(1185, 1580), outputDimensions(source, options.copy(resize = null)))
        assertEquals(Failure.ASPECT, assertThrows(ProcessingFailure::class.java) {
            outputDimensions(source, options.copy(width = 301))
        }.reason)
        assertEquals(Failure.ASPECT, assertThrows(ProcessingFailure::class.java) {
            outputDimensions(source, options.copy(resize = ResizeMode.EXACT, height = 310))
        }.reason)
    }

    @Test fun reportsInsufficientWorkingSpace() {
        val failure = assertThrows(ProcessingFailure::class.java) {
            checkWorkingSpace(File("."), minimum = 42_000, available = 42_000)
        }
        assertEquals(Failure.STORAGE, failure.reason)
        checkWorkingSpace(File("."), minimum = 42_000, available = 2_000_000)
    }
}
