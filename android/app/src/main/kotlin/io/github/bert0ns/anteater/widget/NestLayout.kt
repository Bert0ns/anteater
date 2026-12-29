package io.github.bert0ns.anteater.widget

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal data class NestFrame(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right get() = left + width
    val bottom get() = top + height
}

internal data class NestCircle(val x: Float, val y: Float, val radius: Float)

private data class Point(val x: Float, val y: Float)

/** Packs up to five positive sizes, largest first, around the reserved heading and artwork. */
internal fun layoutNest(bytes: List<Long>, frame: NestFrame, reserved: List<NestFrame> = emptyList()): List<NestCircle> {
    if (bytes.isEmpty()) return emptyList()
    val ratios = bytes.map { sqrt(it.toDouble() / bytes.first()).toFloat() / 2 }
    var diameter = minOf(frame.width, frame.height)
    while (diameter > 0) {
        placeNest(ratios.map { it * diameter }, frame, reserved)?.let { return it }
        diameter -= 1f
    }
    return emptyList()
}

private fun placeNest(radii: List<Float>, frame: NestFrame, reserved: List<NestFrame>): List<NestCircle>? {
    val placed = mutableListOf<NestCircle>()
    for (r in radii) {
        val xs = listOf(frame.left + r, frame.right - r) + reserved.flatMap { listOf(it.left - GAP - r, it.right + GAP + r) }
        val ys = listOf(frame.top + r, frame.bottom - r) + reserved.flatMap { listOf(it.top - GAP - r, it.bottom + GAP + r) }
        val candidates = xs.flatMap { x -> ys.map { y -> Point(x, y) } }.toMutableList()
        for ((i, a) in placed.withIndex()) {
            val distance = a.radius + r + GAP
            for (x in xs) {
                val rest = distance * distance - (x - a.x) * (x - a.x)
                if (rest >= 0) {
                    candidates.add(Point(x, a.y + sqrt(rest)))
                    candidates.add(Point(x, a.y - sqrt(rest)))
                }
            }
            for (y in ys) {
                val rest = distance * distance - (y - a.y) * (y - a.y)
                if (rest >= 0) {
                    candidates.add(Point(a.x + sqrt(rest), y))
                    candidates.add(Point(a.x - sqrt(rest), y))
                }
            }
            for (b in placed.take(i)) {
                val other = b.radius + r + GAP
                val dx = b.x - a.x
                val dy = b.y - a.y
                val separation = hypot(dx, dy)
                if (separation > distance + other || separation < abs(distance - other)) continue
                val along = (distance * distance - other * other + separation * separation) / (2 * separation)
                val across = sqrt((distance * distance - along * along).coerceAtLeast(0f))
                candidates.add(Point(a.x + (along * dx - across * dy) / separation, a.y + (along * dy + across * dx) / separation))
                candidates.add(Point(a.x + (along * dx + across * dy) / separation, a.y + (along * dy - across * dx) / separation))
            }
        }
        val best = candidates.asSequence()
            .filter { (x, y) ->
                x - r >= frame.left - EPSILON &&
                    x + r <= frame.right + EPSILON &&
                    y - r >= frame.top - EPSILON &&
                    y + r <= frame.bottom + EPSILON &&
                    reserved.none {
                        x + r > it.left - GAP + EPSILON &&
                            x - r < it.right + GAP - EPSILON &&
                            y + r > it.top - GAP + EPSILON &&
                            y - r < it.bottom + GAP - EPSILON
                    } &&
                    placed.all { hypot(it.x - x, it.y - y) >= it.radius + r + GAP - EPSILON }
            }
            .minByOrNull { hypot(frame.right - it.x, frame.bottom - it.y) } ?: return null
        placed.add(NestCircle(best.x, best.y, r))
    }
    return placed
}

internal const val NEST_SQUARE_RATIO = 0.70f
private const val GAP = 4f
private const val EPSILON = 0.001f
