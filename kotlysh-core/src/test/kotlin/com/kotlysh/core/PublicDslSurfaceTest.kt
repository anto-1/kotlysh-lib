package com.kotlysh.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Modifier
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PublicDslSurfaceTest {
    @Test
    fun `the public runtime facade exposes the five suspend and five launch entries`() {
        val expected = setOf(
            "runtime", "sh", "py", "node", "ruby",
            "launchRuntime", "launchSh", "launchPy", "launchNode", "launchRuby",
        )
        val methods = Class.forName("com.kotlysh.core.RuntimeDslKt").declaredMethods.filter {
            Modifier.isPublic(it.modifiers) && Modifier.isStatic(it.modifiers) && !it.isSynthetic
        }

        assertEquals(expected, methods.map { it.name }.toSet())
        assertEquals(expected.size, methods.size, "Unexpected overloaded runtime entries: ${methods.map { it.name }}")
    }

    @Test
    fun `built in runtime names and public diagnostic boundary stay canonical`() {
        assertEquals(
            listOf("sh", "py", "node", "ruby"),
            listOf(RuntimeSpecs.Bash.name, RuntimeSpecs.Python.name, RuntimeSpecs.Node.name, RuntimeSpecs.Ruby.name),
        )
        assertFalse(RuntimeResult::class.java.methods.any { it.name == "getResponse" },
            "The internal response envelope must not become a public RuntimeResult property")
        assertEquals(RuntimeResult::class.java,
            RuntimeCallException::class.java.getMethod("getExecution").returnType)
        assertEquals(String::class.java,
            RuntimeCallException::class.java.getMethod("getErrorType").returnType)
        assertEquals(String::class.java,
            RuntimeCallException::class.java.getMethod("getErrorMessage").returnType)
    }

    @Test
    fun `RuntimeScope carries a DslMarker while preserving explicit outer qualification and copy`(): Unit = runBlocking {
        // kotlin.DslMarker uses BINARY retention, so check the compiled annotation classfile bytes.
        val markerClassBytes = checkNotNull(KotlyshDsl::class.java.getResourceAsStream("KotlyshDsl.class")).use {
            it.readAllBytes().toString(Charsets.ISO_8859_1)
        }
        assertTrue("Lkotlin/DslMarker;" in markerClassBytes, "KotlyshDsl must carry @kotlin.DslMarker")
        assertTrue(RuntimeScope::class.java.isAnnotationPresent(KotlyshDsl::class.java))

        val result = py {
            store(listOf(2, 3)) { pyRef ->
                val explicitOuter = sh {
                    val shellValue = "printf 4"().orThrow().stdoutText.toInt()
                    shellValue + this@py.eval<Int>("sum(items)", "items" to pyRef)
                }
                val copied = node {
                    copy(pyRef) { nodeRef -> eval<Int>("items.length", "items" to nodeRef) }
                }
                explicitOuter to copied
            }
        }
        assertEquals(9 to 2, result)
    }
}

/** These wrappers make the Kotlin receiver and generic-result contract a compile-time fixture. */
@Suppress("unused")
private object ExactKotlinRuntimeEntries {
    suspend fun generic(
        spec: RuntimeSpec,
        context: CoroutineContext,
        block: suspend RuntimeScope.() -> String,
    ): String = runtime(spec, context, block = block)

    suspend fun shell(context: CoroutineContext, block: suspend ShScope.() -> String): String =
        sh(context, block = block)

    suspend fun python(context: CoroutineContext, block: suspend PyScope.() -> String): String =
        py(context, block = block)

    suspend fun javascript(context: CoroutineContext, block: suspend NodeScope.() -> String): String =
        node(context, block = block)

    suspend fun ruby(context: CoroutineContext, block: suspend RubyScope.() -> String): String =
        com.kotlysh.core.ruby(context, block = block)

    fun genericLaunch(
        owner: CoroutineScope,
        spec: RuntimeSpec,
        context: CoroutineContext,
        block: suspend RuntimeScope.() -> Unit,
    ): Job = owner.launchRuntime(spec, context, block = block)

    fun shellLaunch(
        owner: CoroutineScope,
        context: CoroutineContext,
        block: suspend ShScope.() -> Unit,
    ): Job = owner.launchSh(context, block = block)

    fun pythonLaunch(
        owner: CoroutineScope,
        context: CoroutineContext,
        block: suspend PyScope.() -> Unit,
    ): Job = owner.launchPy(context, block = block)

    fun javascriptLaunch(
        owner: CoroutineScope,
        context: CoroutineContext,
        block: suspend NodeScope.() -> Unit,
    ): Job = owner.launchNode(context, block = block)

    fun rubyLaunch(
        owner: CoroutineScope,
        context: CoroutineContext,
        block: suspend RubyScope.() -> Unit,
    ): Job = owner.launchRuby(context, block = block)
}
