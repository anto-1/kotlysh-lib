package com.kotlysh.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

@Timeout(60)
class RuntimeSessionConfigTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `sh, py, node, and custom runtime respect cwd and scoped env`(): Unit = runBlocking {
        val workspace = Files.createDirectory(tempDir.resolve("project with spaces")).toRealPath()
        Files.writeString(workspace.resolve("helper.js"), "module.exports = { answer: 42 };\n")
        val customEnv = mapOf("KOTLYSH_CONFIG_TOKEN" to "scoped-é😀")

        val shValues = sh(cwd = workspace, env = customEnv) {
            listOf(
                "pwd -P"().orThrow().stdoutText,
                "printf '%s' \"\$KOTLYSH_CONFIG_TOKEN\""().orThrow().stdoutText,
            )
        }
        assertEquals(listOf(workspace.toString(), "scoped-é😀"), shValues)
        assertEquals("unset", sh { "printf '%s' \"\${KOTLYSH_CONFIG_TOKEN-unset}\""().orThrow().stdoutText })

        val pyValues = py(cwd = workspace, env = customEnv) {
            "import os"().orThrow()
            eval<List<String>>("[os.path.realpath(os.getcwd()), os.environ['KOTLYSH_CONFIG_TOKEN']]")
        }
        assertEquals(listOf(workspace.toString(), "scoped-é😀"), pyValues)

        val nodeValues = node(cwd = workspace, env = customEnv) {
            listOf(
                eval<String>("require('fs').realpathSync(process.cwd())"),
                eval<String>("process.env.KOTLYSH_CONFIG_TOKEN"),
                eval<Int>("require('./helper.js').answer").toString(),
            )
        }
        assertEquals(listOf(workspace.toString(), "scoped-é😀", "42"), nodeValues)

        val customValues = runtime(RuntimeSpecs.Bash, cwd = workspace, env = customEnv) {
            "pwd -P; printf '%s' \"\$KOTLYSH_CONFIG_TOKEN\""().orThrow().stdout
        }
        assertEquals(listOf(workspace.toString(), "scoped-é😀"), customValues)
    }

    @Test
    fun `executable overrides invoke the selected interpreter for sh, py, and node`(): Unit = runBlocking {
        val binDir = Files.createDirectory(tempDir.resolve("bin 'quoted' dir"))
        val bashWrapper = executableScript(
            binDir.resolve("custom-bash"),
            """
                #!/bin/sh
                KOTLYSH_BASH_HOPS=${'$'}(( ${'$'}{KOTLYSH_BASH_HOPS:-0} + 1 ))
                export KOTLYSH_BASH_HOPS
                exec /bin/bash "${'$'}@"
            """.trimIndent(),
        )
        val pythonWrapper = executableScript(
            binDir.resolve("custom-python"),
            """
                #!/bin/sh
                export KOTLYSH_PY_WRAPPER=venv-hit
                exec python3 "${'$'}@"
            """.trimIndent(),
        )
        val nodeWrapper = executableScript(
            binDir.resolve("custom-node"),
            """
                #!/bin/sh
                export KOTLYSH_NODE_WRAPPER=node-hit
                exec node "${'$'}@"
            """.trimIndent(),
        )

        // Interpreter wrappers may perform startup work and must run only once.
        val hops = sh(executable = bashWrapper.toString()) {
            "printf '%s' \"\$KOTLYSH_BASH_HOPS\""().orThrow().stdoutText
        }
        assertEquals("1", hops)
        val fromPath = sh(executable = "custom-bash", env = mapOf("PATH" to binDir.toString())) {
            "printf '%s' \"\$KOTLYSH_BASH_HOPS\""().orThrow().stdoutText
        }
        assertEquals("1", fromPath)

        val pyMarker = py(executable = pythonWrapper.toString()) {
            eval<String>("__import__('os').environ['KOTLYSH_PY_WRAPPER']")
        }
        assertEquals("venv-hit", pyMarker)

        val nodeMarker = node(executable = nodeWrapper.toString()) {
            eval<String>("process.env.KOTLYSH_NODE_WRAPPER")
        }
        assertEquals("node-hit", nodeMarker)

        assertSame(RuntimeSpecs.Bash, RuntimeSpecs.bash())
        assertSame(RuntimeSpecs.Python, RuntimeSpecs.python())
        assertSame(RuntimeSpecs.Node, RuntimeSpecs.node())
        assertSame(RuntimeSpecs.Ruby, RuntimeSpecs.ruby())
        assertEquals("/opt/ruby/bin/ruby", RuntimeSpecs.ruby("/opt/ruby/bin/ruby").command.first())
    }

    @Test
    fun `launch entry points forward cwd, env, and executable`(): Unit = runBlocking {
        val workspace = Files.createDirectory(tempDir.resolve("launched")).toRealPath()
        val env = mapOf("KOTLYSH_LAUNCHED" to "yes")
        val shOut = CompletableDeferred<String>()
        val pyOut = CompletableDeferred<String>()
        val nodeOut = CompletableDeferred<String>()
        val genericOut = CompletableDeferred<String>()

        launchSh(cwd = workspace, env = env, executable = "/bin/bash") {
            shOut.complete("printf '%s:%s' \"\$(pwd -P)\" \"\$KOTLYSH_LAUNCHED\""().orThrow().stdoutText)
        }.join()
        launchPy(cwd = workspace, env = env) {
            pyOut.complete(eval<String>("f\"{__import__('os').path.realpath(__import__('os').getcwd())}:{__import__('os').environ['KOTLYSH_LAUNCHED']}\""))
        }.join()
        launchNode(cwd = workspace, env = env) {
            nodeOut.complete(eval<String>("require('fs').realpathSync(process.cwd()) + ':' + process.env.KOTLYSH_LAUNCHED"))
        }.join()
        launchRuntime(RuntimeSpecs.Bash, cwd = workspace, env = env) {
            genericOut.complete("printf '%s:%s' \"\$(pwd -P)\" \"\$KOTLYSH_LAUNCHED\""().orThrow().stdoutText)
        }.join()

        val expected = "$workspace:yes"
        assertEquals(expected, shOut.await())
        assertEquals(expected, pyOut.await())
        assertEquals(expected, nodeOut.await())
        assertEquals(expected, genericOut.await())
    }

    @Test
    fun `invalid executable and environment text are rejected before launch`(): Unit = runBlocking {
        assertFailsWith<IllegalArgumentException> { RuntimeSpecs.bash("  ") }
        assertFailsWith<IllegalArgumentException> { RuntimeSpecs.python("") }
        assertFailsWith<IllegalArgumentException> { RuntimeSpecs.node("\t") }
        assertFailsWith<IllegalArgumentException> { RuntimeSpecs.ruby(" ") }
        assertFailsWith<IllegalArgumentException> { sh(executable = " ") { } }
        assertFailsWith<IllegalArgumentException> { sh(env = mapOf("BAD\u0000KEY" to "1")) { } }
        assertFailsWith<IllegalArgumentException> { py(env = mapOf("KEY" to "bad\uD800")) { } }
        Unit
    }

    private fun executableScript(path: Path, body: String): Path {
        Files.writeString(path, body + "\n")
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"))
        return path
    }
}
