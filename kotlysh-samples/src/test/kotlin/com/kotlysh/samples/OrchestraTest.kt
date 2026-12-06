package com.kotlysh.samples

import com.kotlysh.core.RuntimeDispatchCompleted
import com.kotlysh.core.RuntimeDispatchStarted
import com.kotlysh.core.RuntimeSessionClosed
import com.kotlysh.core.RuntimeSessionStarted
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Timeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Timeout(20)
class OrchestraTest {
    @Test
    fun `timeline returns empty list when no events were recorded`() {
        assertEquals(emptyList(), timeline(emptyList()))
    }

    @Test
    fun `render handles empty metrics, zero-duration traces, and custom runtime colors`(): Unit = runBlocking {
        val emptyReport = render(
            census = emptyMap(),
            survey = Survey(modules = emptyList(), largest = listOf(Entry("Empty.kt", 0))),
            cadence = emptyList(),
            timeline = emptyList(),
        )
        assertFalse("NaN" in emptyReport, emptyReport)
        assertFalse("Infinity" in emptyReport, emptyReport)
        assertFalse("undefined" in emptyReport, emptyReport)
        assertTrue("peak 0" in emptyReport, emptyReport)

        val sameMillis = listOf(
            RuntimeSessionStarted("s1", "ruby", 1_000L, 42L, listOf("ruby")),
            RuntimeDispatchStarted("s1", "ruby", 1_000L, 1L, null, "puts 1"),
            RuntimeDispatchCompleted("s1", "ruby", 1_000L, 1L, 0L, 0, false, false, false, false, 1, 0),
            RuntimeSessionClosed("s1", "ruby", 1_000L, 42L, false),
        )
        val zeroDurationReport = render(
            census = mapOf("commits" to 0),
            survey = Survey(modules = listOf(Entry("mod", 0)), largest = listOf(Entry("Zero.kt", 0))),
            cadence = listOf(0),
            timeline = timeline(sameMillis),
        )
        assertFalse("NaN" in zeroDurationReport, zeroDurationReport)
        assertFalse("undefined" in zeroDurationReport, zeroDurationReport)
        assertTrue("\u001B[37mruby " in zeroDurationReport, zeroDurationReport)
        assertTrue("0 ms" in zeroDurationReport, zeroDurationReport)
    }
}
