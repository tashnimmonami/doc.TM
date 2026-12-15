package org.doctm.processing

import kotlin.math.hypot
import kotlin.math.roundToInt

data class ScanPoint(val x: Float, val y: Float)

data class ScanCorners(val topLeft: ScanPoint, val topRight: ScanPoint, val bottomRight: ScanPoint, val bottomLeft: ScanPoint) {
    val points get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    val valid: Boolean get() {
        val points = points
        return points.all { it.x in 0f..1f && it.y in 0f..1f } &&
            points.indices.all { index ->
                val a = points[index]
                val b = points[(index + 1) % 4]
                val c = points[(index + 2) % 4]
                val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
                cross > .002f && hypot(b.x - a.x, b.y - a.y) >= .035f
            }
    }

    fun move(index: Int, point: ScanPoint): ScanCorners {
        val updated = points.toMutableList()
        updated[index] = ScanPoint(point.x.coerceIn(0f, 1f), point.y.coerceIn(0f, 1f))
        return from(updated).takeIf { it.valid } ?: this
    }

    fun dimensions(source: Pixels): Pixels {
        fun distance(a: ScanPoint, b: ScanPoint) = hypot((a.x - b.x) * source.width, (a.y - b.y) * source.height)
        val width = (distance(topLeft, topRight) + distance(bottomLeft, bottomRight)) / 2
        val height = (distance(topLeft, bottomLeft) + distance(topRight, bottomRight)) / 2
        return Pixels(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1))
    }

    companion object {
        val Full = ScanCorners(ScanPoint(0f, 0f), ScanPoint(1f, 0f), ScanPoint(1f, 1f), ScanPoint(0f, 1f))
        fun from(points: List<ScanPoint>) = ScanCorners(points[0], points[1], points[2], points[3])
    }
}

class ScanStability {
    private var anchor: ScanCorners? = null
    private var since = 0L
    private var last = 0L
    private var count = 0

    fun stable(corners: ScanCorners?, now: Long): Boolean {
        val previous = anchor
        if (corners == null || previous == null || now - last > 450 ||
            previous.points.zip(corners.points).any { (a, b) -> hypot(a.x - b.x, a.y - b.y) > .035f }
        ) {
            anchor = corners
            since = now
            count = 0
        }
        last = now
        if (corners == null) return false
        count++
        return count >= 5 && now - since >= 850
    }
}
