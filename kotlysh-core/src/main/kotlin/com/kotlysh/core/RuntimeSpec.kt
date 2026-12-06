package com.kotlysh.core

import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class RuntimeSpec(
    val name: String,
    val command: List<String>,
    val wrap: (script: String, marker: String) -> String,
    val requestWrapper: ((request: JsonObject, marker: String) -> String)? = null,
    val jsonNumberPolicy: RuntimeJsonNumberPolicy = RuntimeJsonNumberPolicy.Json,
) {
    /** Convenience constructor for raw runtimes using trailing-lambda syntax. */
    constructor(name: String, command: List<String>, wrap: (script: String, marker: String) -> String) :
        this(name, command, wrap, null, RuntimeJsonNumberPolicy.Json)

    init {
        require(name.isNotBlank()) { "Runtime name must not be blank" }
        require(command.isNotEmpty()) { "Runtime command must not be empty" }
    }
}

object RuntimeSpecs {
    val Bash = RuntimeSpec(
        name = "sh",
        // The session reads its scriptlets from descriptor 3 so that commands
        // inherit an empty stdin. A command reading stdin (`cat`, `read`, `ssh`)
        // would otherwise consume the following completion frame as its input.
        // `exec` keeps the launched process identity for ownership and cleanup.
        command = listOf(
            "/bin/bash", "--noprofile", "--norc", "-c",
            "exec /bin/bash --noprofile --norc /dev/fd/3 3<&0 </dev/null",
        ).immutableSnapshot(),
        wrap = { script, marker ->
            // The runtime supplies a unique ASCII marker for each dispatch.
            // Avoid writing a fixed user-visible status variable between fragments.
            val status = "__kotlysh_status_" + marker.filter {
                it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_'
            }
            buildString {
                // Evaluate the scriptlet as one quoted word. Trailing blanks,
                // escapes and Unicode whitespace remain its own source, and a
                // syntax error or unfinished quote, here-document or compound
                // command fails this dispatch instead of consuming the
                // completion bookkeeping that follows.
                append("\\builtin eval '")
                for (character in script) {
                    if (character == '\'') append("'\\''") else append(character)
                }
                appendLine("'")
                appendLine("$status=$?")
                appendLine("\\builtin printf '%s:%s\\n' '$marker' \"\$$status\"")
                appendLine("\\builtin printf '%s:%s\\n' '$marker' \"\$$status\" >&2")
                appendLine("\\builtin unset '$status'")
            }
        },
    )

    val Python = RuntimeSpec(
        name = "py",
        command = listOf("python3", "-u", "-c", driverSource("python_driver.py")).immutableSnapshot(),
        wrap = ::driverRequest,
        requestWrapper = ::structuredRequest,
        jsonNumberPolicy = RuntimeJsonNumberPolicy.Python,
    )

    val Node = RuntimeSpec(
        name = "node",
        command = listOf("node", "-e", driverSource("node_driver.js")).immutableSnapshot(),
        wrap = ::driverRequest,
        requestWrapper = ::structuredRequest,
        jsonNumberPolicy = RuntimeJsonNumberPolicy.JavaScript,
    )

    val Ruby = RuntimeSpec(
        name = "ruby",
        command = listOf("ruby", "-e", driverSource("ruby_driver.rb")).immutableSnapshot(),
        wrap = ::driverRequest,
    )

    /** Returns the Bash spec configured to launch [executable]. */
    fun bash(executable: String = "/bin/bash"): RuntimeSpec {
        require(executable.isNotBlank()) { "executable must not be blank" }
        return if (executable == "/bin/bash") Bash else Bash.copy(
            command = listOf(
                "/bin/sh", "-c",
                "exec \"\$0\" --noprofile --norc /dev/fd/3 3<&0 </dev/null",
                executable,
            ).immutableSnapshot(),
        )
    }

    /** Returns the Python spec configured to launch [executable], such as a virtualenv interpreter. */
    fun python(executable: String = "python3"): RuntimeSpec = Python.replacingExecutable(executable)

    /** Returns the Node spec configured to launch [executable]. */
    fun node(executable: String = "node"): RuntimeSpec = Node.replacingExecutable(executable)

    /** Returns the Ruby spec configured to launch [executable]. */
    fun ruby(executable: String = "ruby"): RuntimeSpec = Ruby.replacingExecutable(executable)

    private fun RuntimeSpec.replacingExecutable(executable: String): RuntimeSpec {
        require(executable.isNotBlank()) { "executable must not be blank" }
        return if (executable == command.first()) this
        else copy(command = (listOf(executable) + command.drop(1)).immutableSnapshot())
    }

    private fun driverRequest(script: String, marker: String): String =
        structuredRequest(buildJsonObject {
            put("op", "exec")
            put("code", base64(script))
        }, marker)

    private fun structuredRequest(request: JsonObject, marker: String): String =
        JsonObject(request + mapOf("version" to JsonPrimitive(1), "marker" to JsonPrimitive(marker)))
            .toJsonWireString() + "\n"

    private fun base64(value: String): String {
        return Base64.getEncoder().encodeToString(value.toRuntimeSourceUtf8())
    }

    private fun driverSource(name: String): String =
        checkNotNull(RuntimeSpecs::class.java.getResource("/com/kotlysh/core/$name")) {
            "Missing packaged runtime driver: $name"
        }.readText()
}
