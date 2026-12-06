package com.kotlysh.core

/** The type of the [defer] execution modifier. */
class DeferExecution internal constructor() {
    override fun toString(): String = "defer"
}

/**
 * Execution modifier for string invocation: `"code"(defer)` keeps the ordinary
 * scriptlet form and returns a [HeldScriptlet] instead of executing it.
 */
val defer: DeferExecution = DeferExecution()

/**
 * A zero-process scope for declaring [HeldScriptlet] values using the same
 * `"code"(defer)` invocation form without starting an interpreter subprocess.
 */
@KotlyshDsl
class ScriptletScope @PublishedApi internal constructor(
    /** Canonical name of the runtime targeted by scriptlets declared in this scope. */
    val runtime: String,
) {
    /** Defers this scriptlet for [runtime] without starting a process. */
    @Suppress("UNUSED_PARAMETER")
    operator fun String.invoke(modifier: DeferExecution): HeldScriptlet =
        HeldScriptlet(runtime, this)
}

/**
 * A scriptlet whose execution is deferred. It records its normalized source and
 * the canonical runtime name it was written for, and owns no session: invoke it
 * as `unit()` inside any live session of that runtime, any number of times.
 */
class HeldScriptlet(
    runtime: String,
    script: String,
) {
    /** Canonical name of the runtime this scriptlet was written for. */
    val runtime: String

    /** The normalized source that an invocation dispatches. */
    val script: String

    init {
        require(runtime.isNotBlank()) { "Runtime name must not be blank" }
        val normalized = script.normalizeKotlyshScript()
        normalized.requireUtf8Source()
        this.runtime = runtime
        this.script = normalized
    }

    /** Creates a deferred scriptlet targeting [spec] without starting a process. */
    constructor(spec: RuntimeSpec, script: String) : this(spec.name, script)

    override fun equals(other: Any?): Boolean =
        other is HeldScriptlet && runtime == other.runtime && script == other.script

    override fun hashCode(): Int = 31 * runtime.hashCode() + script.hashCode()

    override fun toString(): String = "HeldScriptlet(runtime=$runtime)"

    companion object {
        /** Declares deferred scriptlets for [runtime] without starting a process. */
        inline fun <T> forRuntime(runtime: String, block: ScriptletScope.() -> T): T {
            require(runtime.isNotBlank()) { "Runtime name must not be blank" }
            return ScriptletScope(runtime).block()
        }

        /** Declares deferred scriptlets for [spec] without starting a process. */
        inline fun <T> forRuntime(spec: RuntimeSpec, block: ScriptletScope.() -> T): T =
            forRuntime(spec.name, block)

        /** Declares deferred shell scriptlets without starting a Bash process. */
        inline fun <T> sh(block: ScriptletScope.() -> T): T = forRuntime(RuntimeSpecs.Bash, block)

        /** Declares deferred Python scriptlets without starting a Python process. */
        inline fun <T> py(block: ScriptletScope.() -> T): T = forRuntime(RuntimeSpecs.Python, block)

        /** Declares deferred Node scriptlets without starting a Node process. */
        inline fun <T> node(block: ScriptletScope.() -> T): T = forRuntime(RuntimeSpecs.Node, block)

        /** Declares deferred Ruby scriptlets without starting a Ruby process. */
        inline fun <T> ruby(block: ScriptletScope.() -> T): T = forRuntime(RuntimeSpecs.Ruby, block)
    }
}
