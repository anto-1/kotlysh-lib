package com.kotlysh.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Timeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@Timeout(60)
class HeldScriptletTest {
    @Test
    fun `a held scriptlet dispatches nothing until it is invoked`(): Unit = runBlocking {
        val trace = RuntimeTraceBuffer()
        withRuntimeTrace(trace) {
            sh {
                val probes = mapOf(
                    "user" to "id -un"(defer),
                    "count" to "echo \$((++count))"(defer),
                )
                assertEquals(0, trace.events.count { it is RuntimeDispatchStarted })

                assertTrue(probes.getValue("user")().orThrow().stdoutText.isNotBlank())
                // Each invocation is an ordinary dispatch in this session.
                assertEquals(listOf("1", "2"), List(2) { probes.getValue("count")().stdoutText })
                assertEquals(3, trace.events.count { it is RuntimeDispatchStarted })
            }
        }
    }

    @Test
    fun `held scriptlets outlive their block and run in any session of their runtime`(): Unit = runBlocking {
        val bump = sh { "echo \$((++count))"(defer) }
        val steps = py { listOf("print('one')"(defer), "print('two')"(defer)) }

        assertEquals("sh", bump.runtime)
        assertEquals("echo \$((++count))", bump.script)
        // State belongs to the invoking session, not to the unit.
        assertEquals(List(3) { "1" }, List(3) { async { sh { bump().stdoutText } } }.awaitAll())
        assertEquals(listOf("one", "two"), py { steps.map { it().orThrow().stdoutText } })
    }

    @Test
    fun `a held scriptlet keeps multiline normalization and dispatch options`(): Unit = runBlocking {
        sh {
            val unit = """
                printf 'first\n'
                printf 'second\n'
            """(defer)
            assertEquals("printf 'first\\n'\nprintf 'second\\n'", unit.script)
            assertEquals(listOf("first", "second"), unit().stdout)

            val lines = RuntimeOutputBuffer()
            unit(output = lines)
            assertEquals(listOf("first", "second"), lines.stdout)
            assertTrue("sleep 5"(defer)(timeout = 200.milliseconds).timedOut)
        }
    }

    @Test
    fun `a held scriptlet is refused by another runtime without disturbing it`(): Unit = runBlocking {
        val shell = sh { "echo shell"(defer) }
        py {
            val failure = assertFailsWith<IllegalArgumentException> { shell() }
            assertEquals("A scriptlet held for sh cannot run in a py session", failure.message)
            assertEquals(4, eval<Int>("2 + 2"))
            // The defer modifier and the reference-retaining hold(...) are distinct in structured scopes.
            assertEquals(3, hold("[1, 2, 3]") { items -> eval<Int>("len(items)", "items" to items) })
            assertEquals("held", "print('held')"(defer)().stdoutText)
            assertEquals("defer", defer.toString())
        }
    }

    @Test
    fun `held scriptlets can be created without starting any subprocess`(): Unit = runBlocking {
        val trace = RuntimeTraceBuffer()
        val (direct, scoped, python, javascript, ruby) = withRuntimeTrace(trace) {
            val direct = HeldScriptlet(
                RuntimeSpecs.Bash,
                """
                    printf 'one\n'
                    printf 'two\n'
                """,
            )
            val scoped = HeldScriptlet.sh {
                mapOf(
                    "direct" to """
                        printf 'one\n'
                        printf 'two\n'
                    """(defer),
                    "bump" to "echo \$((++count))"(defer),
                )
            }
            val python = HeldScriptlet.py { "print('py-ok')"(defer) }
            val javascript = HeldScriptlet.node { "console.log('node-ok')"(defer) }
            val ruby = HeldScriptlet.ruby { "puts 'ruby-ok'"(defer) }
            listOf(direct, scoped, python, javascript, ruby)
        }
        assertTrue(trace.events.isEmpty(), "Declaring scriptlets must not start any session: ${trace.events}")
        assertTrue(ScriptletScope::class.java.isAnnotationPresent(KotlyshDsl::class.java))

        val directUnit = direct as HeldScriptlet
        @Suppress("UNCHECKED_CAST")
        val scopedMap = scoped as Map<String, HeldScriptlet>
        assertEquals(directUnit, scopedMap.getValue("direct"))
        assertEquals(directUnit.hashCode(), scopedMap.getValue("direct").hashCode())
        assertEquals("ruby", (ruby as HeldScriptlet).runtime)

        assertEquals(listOf("one", "two"), sh { directUnit().orThrow().stdout })
        assertEquals(List(2) { "1" }, List(2) { async { sh { scopedMap.getValue("bump")().orThrow().stdoutText } } }.awaitAll())
        assertEquals("py-ok", py { (python as HeldScriptlet)().orThrow().stdoutText })
        assertEquals("node-ok", node { (javascript as HeldScriptlet)().orThrow().stdoutText })
        assertEquals(HeldScriptlet("custom", "noop"), HeldScriptlet.forRuntime("custom") { "noop"(defer) })
    }

    @Test
    fun `standalone HeldScriptlet validates runtime name and UTF-16 source`() {
        assertFailsWith<IllegalArgumentException> { HeldScriptlet("  ", "echo hi") }
        assertFailsWith<IllegalArgumentException> { HeldScriptlet.forRuntime("") { "echo hi"(defer) } }
        assertFailsWith<IllegalArgumentException> { HeldScriptlet("sh", "bad:\uD800") }
        assertFailsWith<IllegalArgumentException> { HeldScriptlet.sh { "bad:\uDC00"(defer) } }
    }
}
