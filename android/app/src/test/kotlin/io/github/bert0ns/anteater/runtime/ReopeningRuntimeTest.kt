package io.github.bert0ns.anteater.runtime

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ReopeningRuntimeTest {
    private val events = mutableListOf<String>()
    private var opened = 0

    private val runtime = ReopeningRuntime {
        val id = ++opened
        Thread.sleep(50) // long enough for parallel first runs to overlap
        events += "open $id"
        object : ModelRuntime {
            override fun run(inputs: Map<String, Tensor>): Map<String, Tensor> = emptyMap<String, Tensor>().also { synchronized(events) { events += "run $id" } }

            override fun close() {
                events += "close $id"
            }
        }
    }

    @Test
    fun `it opens on the first run, and again after a close`() {
        runtime.close()
        assertEquals(emptyList<String>(), events)

        runtime.run(emptyMap())
        runtime.run(emptyMap())
        runtime.close()
        runtime.close()
        runtime.run(emptyMap())

        assertEquals(listOf("open 1", "run 1", "run 1", "close 1", "open 2", "run 2"), events)
    }

    @Test
    fun `parallel first runs share one session`() {
        val pool = Executors.newFixedThreadPool(8)
        repeat(64) { pool.execute { runtime.run(emptyMap()) } }
        pool.shutdown()
        pool.awaitTermination(10, TimeUnit.SECONDS)

        assertEquals(1, opened)
        assertEquals(64, events.count { it == "run 1" })
    }
}
