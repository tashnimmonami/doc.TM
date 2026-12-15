package org.doctm.processing

import android.graphics.Bitmap
import kotlin.math.atan2
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

object ScanVision {
    val available: Boolean by lazy {
        try {
            OpenCVLoader.initLocal()
        } catch (_: LinkageError) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    fun detect(bitmap: Bitmap): ScanCorners? {
        if (!available) return null
        val rgba = Mat()
        val gray = Mat()
        return try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            detect(gray)
        } catch (_: RuntimeException) {
            null
        } finally {
            rgba.release()
            gray.release()
        }
    }

    fun detectLuma(luma: ByteArray, width: Int, height: Int, rotation: Int): ScanCorners? {
        if (!available) return null
        val gray = Mat(height, width, CvType.CV_8UC1)
        return try {
            gray.put(0, 0, luma)
            when (rotation) {
                90 -> Core.rotate(gray, gray, Core.ROTATE_90_CLOCKWISE)
                180 -> Core.rotate(gray, gray, Core.ROTATE_180)
                270 -> Core.rotate(gray, gray, Core.ROTATE_90_COUNTERCLOCKWISE)
            }
            detect(gray)
        } catch (_: RuntimeException) {
            null
        } finally {
            gray.release()
        }
    }

    private fun detect(gray: Mat): ScanCorners? {
        if (minOf(gray.cols(), gray.rows()) < 24) return null
        val edges = Mat()
        val hierarchy = Mat()
        val contours = mutableListOf<MatOfPoint>()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
        val frameArea = gray.rows().toDouble() * gray.cols()
        try {
            Imgproc.GaussianBlur(gray, edges, Size(5.0, 5.0), 0.0)
            Imgproc.Canny(edges, edges, 45.0, 135.0)
            Imgproc.morphologyEx(edges, edges, Imgproc.MORPH_CLOSE, kernel)
            Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            return contours.map { it to Imgproc.contourArea(it) }
                .filter { (_, area) -> area in frameArea * .16..frameArea * .94 }
                .sortedByDescending { (_, area) -> area }
                .firstNotNullOfOrNull { (contour, _) ->
                    val curve = MatOfPoint2f(*contour.toArray())
                    val polygon = MatOfPoint2f()
                    try {
                        Imgproc.approxPolyDP(curve, polygon, Imgproc.arcLength(curve, true) * .022, true)
                        val vertices = polygon.toArray()
                        if (vertices.size != 4) return@firstNotNullOfOrNull null
                        val centerX = vertices.map { it.x }.average()
                        val centerY = vertices.map { it.y }.average()
                        val ordered = vertices.sortedBy { atan2(it.y - centerY, it.x - centerX) }
                        val start = ordered.indices.minBy { ordered[it].x / gray.cols() + ordered[it].y / gray.rows() }
                        val corners = ScanCorners.from(List(4) { index ->
                            val p = ordered[(start + index) % 4]
                            ScanPoint((p.x / (gray.cols() - 1)).toFloat(), (p.y / (gray.rows() - 1)).toFloat())
                        })
                        corners.takeIf { it.valid && it.points.all { p -> p.x in .01f.. .99f && p.y in .01f.. .99f } }
                    } finally {
                        curve.release()
                        polygon.release()
                    }
                }
        } finally {
            contours.forEach { it.release() }
            hierarchy.release()
            edges.release()
            kernel.release()
        }
    }

    fun enhance(bitmap: Bitmap, filter: ScanFilter, shadows: Boolean) {
        if (filter == ScanFilter.COLOR && !shadows) return
        if (!available) throw ProcessingFailure(Failure.PROCESS)
        val rgba = Mat()
        val gray = Mat()
        val reduced = Mat()
        val background = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(15.0, 15.0))
        try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            if (shadows) {
                val size = Pixels(gray.cols(), gray.rows()).boundedDimension(192)
                Imgproc.resize(gray, reduced, Size(size.width.toDouble(), size.height.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                Imgproc.dilate(reduced, reduced, kernel)
                Imgproc.GaussianBlur(reduced, reduced, Size(15.0, 15.0), 0.0)
                Imgproc.resize(reduced, background, gray.size())
                Core.max(background, org.opencv.core.Scalar(24.0), background)
                if (filter == ScanFilter.COLOR) {
                    Imgproc.cvtColor(background, background, Imgproc.COLOR_GRAY2RGBA)
                    Core.divide(rgba, background, rgba, 255.0)
                } else {
                    Core.divide(gray, background, gray, 255.0)
                }
            }
            when (filter) {
                ScanFilter.COLOR, ScanFilter.GRAYSCALE -> Unit
                ScanFilter.BLACK_WHITE -> Imgproc.adaptiveThreshold(
                    gray, gray, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, 31, 12.0,
                )
                ScanFilter.CONTRAST -> {
                    val clahe = Imgproc.createCLAHE(2.4, Size(8.0, 8.0))
                    try {
                        clahe.apply(gray, gray)
                    } finally {
                        clahe.collectGarbage()
                        clahe.clear()
                    }
                }
            }
            if (filter != ScanFilter.COLOR) Imgproc.cvtColor(gray, rgba, Imgproc.COLOR_GRAY2RGBA)
            Utils.matToBitmap(rgba, bitmap)
        } finally {
            kernel.release()
            background.release()
            reduced.release()
            gray.release()
            rgba.release()
        }
    }
}
