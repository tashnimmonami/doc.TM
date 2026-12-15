package org.doctm

import org.doctm.processing.CropBounds
import org.doctm.processing.CropInsets
import org.doctm.processing.CropRatio
import org.doctm.processing.cropBounds
import org.doctm.processing.Failure
import org.doctm.processing.Options
import org.doctm.processing.OutputFormat
import org.doctm.processing.Pixels
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.ResizeMode
import org.doctm.processing.cropDimensions
import org.doctm.processing.inputSignature
import org.doctm.processing.outputDimensions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GeometryTest {
    private val original = Pixels(1600, 1200)
    private val jpg = Options(OutputFormat.JPEG)

    @Test fun proportionalResize() {
        assertEquals(Pixels(800, 600), outputDimensions(original, jpg.copy(resize = ResizeMode.WIDTH, width = 800)))
        assertEquals(Pixels(800, 600), outputDimensions(original, jpg.copy(resize = ResizeMode.HEIGHT, height = 600)))
        assertEquals(Pixels(400, 300), outputDimensions(original, jpg.copy(resize = ResizeMode.PERCENT, percentage = 25)))
    }

    @Test fun exactResizeAndOrientation() {
        assertEquals(Pixels(333, 444), outputDimensions(original, jpg.copy(resize = ResizeMode.EXACT, width = 333, height = 444)))
        assertEquals(Pixels(1200, 1600), outputDimensions(original, jpg.copy(rotation = 90)))
        assertEquals(Pixels(1584, 891), cropDimensions(Pixels(1599, 1231), CropRatio.WIDE))
    }

    @Test fun rejectsInvalidOrExcessiveOutput() {
        val invalid = assertThrows(ProcessingFailure::class.java) {
            outputDimensions(original, jpg.copy(resize = ResizeMode.PERCENT, percentage = 0))
        }
        val excessive = assertThrows(ProcessingFailure::class.java) {
            outputDimensions(original, jpg.copy(resize = ResizeMode.EXACT, width = 8192, height = 8192))
        }
        assertEquals(Failure.DIMENSIONS, invalid.reason)
        assertEquals(Failure.DIMENSIONS, excessive.reason)
    }

    @Test fun freeformCoordinatesAndResizeUseTheRotatedImage() {
        val insets = CropInsets(left = 10, top = 25, right = 20, bottom = 40)
        assertEquals(CropBounds(120, 400, 960, 960), cropBounds(Pixels(1200, 1600), CropRatio.FREEFORM, insets))
        val edits = jpg.copy(rotation = 90, crop = CropRatio.FREEFORM, cropInsets = insets)
        assertEquals(Pixels(840, 560), outputDimensions(original, edits))
        assertEquals(Pixels(420, 280), outputDimensions(original, edits.copy(resize = ResizeMode.PERCENT, percentage = 50)))
        assertThrows(ProcessingFailure::class.java) {
            cropBounds(original, CropRatio.FREEFORM, CropInsets(left = 60, right = 40))
        }
    }

    @Test fun detectsSignaturesAndRejectsAnimatedWebp() {
        assertEquals(OutputFormat.JPEG, inputSignature(byteArrayOf(-1, -40, -1)))
        assertEquals(OutputFormat.PNG, inputSignature(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)))
        assertNull(inputSignature("not an image".toByteArray()))
        val webp = "RIFF0000WEBPVP8X00000".toByteArray()
        assertEquals(OutputFormat.WEBP, inputSignature(webp))
        webp[20] = 2
        assertNull(inputSignature(webp))
    }
}
