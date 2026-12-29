package io.github.bert0ns.anteater.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class NestLayoutTest {
    @Test
    fun `one to five categories fit the frame and keep their area ratios`() {
        for (frame in listOf(NestFrame(0f, 0f, 100f, 260f), NestFrame(116f, 10f, 300f, 130f), NestFrame(0f, 0f, 30f, 22f))) {
            checkFrame(frame)
        }
    }

    private fun checkFrame(frame: NestFrame) {
        for (count in 1..5) {
            for (bytes in listOf(List(count) { 100L }, List(count) { if (it == 0) 100L else 1L })) {
                val circles = layoutNest(bytes, frame)
                assertEquals(count, circles.size)
                assertEquals(circles, layoutNest(bytes, frame))
                val first = circles.first()
                for ((i, circle) in circles.withIndex()) {
                    assertTrue(circle.x - circle.radius >= frame.left - EPSILON)
                    assertTrue(circle.y - circle.radius >= frame.top - EPSILON)
                    assertTrue(circle.x + circle.radius <= frame.left + frame.width + EPSILON)
                    assertTrue(circle.y + circle.radius <= frame.top + frame.height + EPSILON)
                    assertEquals(bytes[i].toDouble() / bytes[0], (circle.radius / first.radius).toDouble() * (circle.radius / first.radius), 0.00001)
                    for (other in circles.take(i)) {
                        assertTrue(hypot(other.x - circle.x, other.y - circle.y) + EPSILON >= other.radius + circle.radius)
                        assertTrue(
                            kotlin.math.abs(other.x - circle.x) >= (other.radius + circle.radius) * NEST_SQUARE_RATIO ||
                                kotlin.math.abs(other.y - circle.y) >= (other.radius + circle.radius) * NEST_SQUARE_RATIO,
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val EPSILON = 0.001f
    }
}
