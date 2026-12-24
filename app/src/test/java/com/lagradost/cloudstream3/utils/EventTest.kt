package com.lagradost.cloudstream3.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class EventTest {
    @Test
    fun observers_can_remove_themselves_and_one_failure_does_not_stop_the_rest() {
        val event = Event<Int>()
        var calls = 0
        lateinit var once: (Int) -> Unit
        once = { calls++; event -= once }
        event += once
        event += { throw IllegalStateException("broken observer") }
        event += { calls++ }
        event(1)
        event(2)
        assertEquals(3, calls)
        assertEquals(2, event.size)
    }

    @Test
    fun survives_many_threads() {
        val event = Event<Int>()
        val failure = AtomicReference<Throwable>()
        val calls = AtomicInteger()
        (0 until 8).map { n ->
            thread {
                try {
                    repeat(2_000) {
                        val observer: (Int) -> Unit = { calls.incrementAndGet() }
                        event += observer
                        event(n)
                        event -= observer
                    }
                } catch (t: Throwable) {
                    failure.set(t)
                }
            }
        }.forEach { it.join() }
        assertEquals(null, failure.get())
        assertTrue(calls.get() >= 16_000)
        assertEquals(0, event.size)
    }
}
