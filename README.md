<p align="center">
  <img src="assets/kotlysh-logo.png" alt="Kotlysh" width="395">
</p>

<h1 align="center">Kotlysh</h1>

<p align="center">
  <b>The full polyglot DSL: Kotlin orchestrates, every language executes.</b>
</p>

Real work spans languages. The shell has the tools and Python has the
libraries. The glue between them tends to be ad hoc: a shell script calling
Python, Python shelling out through `subprocess`, values passed as text and
parsed again on the other side.

Kotlysh puts the whole plan in one typed Kotlin file. Raw execution uses one
construct: inside a runtime block, a string is code, and invoking it runs it
(with a small set of structured verbs — `eval`, `evaluate`, `hold`, `store`,
`read`, `copy`, and `value` — when typed data or retained foreign objects cross
the boundary).

```kotlin
sh { "git status --short"() }
py { "print(sum(range(10)))"() }
```

Each `sh { }` or `py { }` block is a live interpreter running real code in its
own language. Kotlin coroutines decide what runs, in what order, with which
data, and what happens when something fails.

```kotlin
val total: Int = withTimeout(2.seconds) {
    // Five shells, each one slow, all running at once.
    val numbers: List<Int> = (1..5).map { n ->
        async {
            sh(env = mapOf("N" to n.toString())) {
                "sleep 0.\$N; echo \"\$N\""().orThrow().stdoutText.toInt()
            }
        }
    }.awaitAll()

    // One Python session keeps state alive across a Kotlin loop; values travel as bindings.
    py {
        """
            total = 0
            def add_square(n):
                global total
                total += n * n
                return total
        """().orThrow()
        for (n in numbers) eval<Int>("add_square(n)", "n" to value(n))
        eval<Int>("total")
    }
}
// total == 55
```

Five shells sleep in parallel, so the whole thing takes a little over half a
second instead of a second and a half. Python accumulates across a plain Kotlin `for`
loop because the interpreter stays alive between scriptlets, and the answer
comes back as an `Int`. One `withTimeout` bounds all six interpreters: if it
fires, they are stopped.

Shell and Python are where most work starts, so this guide stays with them. The
DSL itself is polyglot by nature: `"code"()` means the same thing for
[any runtime](#polyglot-by-nature) you give it.

## Why Kotlysh

- **Every ecosystem, one file.** Use pandas, requests and the whole Unix
  toolbox side by side, each in its native language, without wrappers or bindings.
- **A typed control plane.** Sequencing and data flow are ordinary Kotlin, so
  the compiler checks the shape of the plan before anything runs. Values cross
  language boundaries as typed data, never as text pasted into source.
- **Coroutines are the orchestrator.** `async`/`await` is the dependency graph.
  `select` races implementations. `withTimeout` around a block stops the
  interpreters inside it, along with the processes they started.
- **State with a lifetime.** A session keeps its working directory, imports and
  variables between steps. A loaded dataset or model stays in the language that
  owns it, for exactly as long as its block, while Kotlin asks it typed questions.
- **Failure is defined, not improvised.** Exit codes, deadlines, output limits
  and dead interpreters all have one documented behaviour. A failed step can be
  inspected, or thrown with `.orThrow()`.
- **Every run explains itself.** The runtime records each session and dispatch
  with timing, status and data lineage, as structured events you can keep.

## Built for agents, readable by people

Kotlysh lets an LLM reason about orchestration in very few tokens: parallelism,
ordering, retries, deadlines and data movement are each one familiar Kotlin
construct rather than a page of glue.

- **A plan instead of a transcript.** An agent that writes a Kotlysh task has
  produced code a person can read, diff, approve and run again, not a stream of
  one-off tool calls.
- **Checked before it acts.** Type and structure mistakes in the control plane
  are compile errors, caught before the first command has any side effect.
- **Inspectable as data.** `"code"(defer)` declares a scriptlet without running
  it (including inside zero-process `HeldScriptlet.sh { }` blocks), so a plan
  can be built, reviewed and scheduled before anything executes.
- **An audit trail for free.** The trace says what ran, where, for how long and
  with what result, and identifies the scriptlet behind every dispatch.

## See it run

`./gradlew :kotlysh-samples:runOrchestra -q` surveys a repository across
twelve interpreters in well under a second, races three runtimes to
fingerprint the sources, and ends by charting itself from its own trace:

```
 What ran, as the runtime recorded it   █ running  ─ alive  ✗ killed
   sh   ──████████████─────────
   sh                           ─█████───────
   sh                            ███████──────
   sh                             ██───────
   sh                              ███─────
   sh                              ███─────
   sh                              ██████─────
   sh                              ███──────
   py                                         ──████████████████████████─██████─██████──────
   sh                                             █████───────
   py                                              ████████████─────✗
   node                                            ─███████████──────✗
        0                                                                             143 ms
```

The two `✗` marks are the losers of the race, stopped mid-computation. The
whole demo is
[one file](kotlysh-samples/src/main/kotlin/com/kotlysh/samples/Orchestra.kt).

## The basics

```kotlin
import com.kotlysh.core.*
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val where = sh {
        "cd /tmp"()                         // state persists in the session
        "export NAME=kotlysh"()
        "echo \"\$NAME in \$PWD\""().stdoutText
    }
    println(where)                          // kotlysh in /tmp
}
```

- `sh { }`, `py { }`, `node { }` and `ruby { }` each start one interpreter, run
  the block, close the interpreter and return the block's last expression.
- Every runtime block (and `launch*` helper) accepts optional `cwd: Path?` and
  `env: Map<String, String>`; the built-in blocks also accept
  `executable: String?` (for example, a virtualenv/uv Python binary), and
  `py { }` / `node { }` accept `json: Json` for custom serialization settings.
- `"code"()` or `"""code"""()` dispatches a scriptlet into that session and
  returns a `RuntimeResult` once its output is captured.
- Dot access observes the result: `.stdout`, `.stderr`, `.stdoutText`,
  `.stderrText`, `.exitCode`, `.ok`.
- `@KotlyshDsl` marks `RuntimeScope` (and `ScriptletScope`), so nesting blocks
  such as `py { sh { ... } }` cannot accidentally dispatch to the outer runtime
  without explicit `this@py` qualification.

```kotlin
val lenient = Json { ignoreUnknownKeys = true }

py(cwd = projectDir, env = mapOf("PYTHONOPTIMIZE" to "1"), executable = ".venv/bin/python", json = lenient) {
    val info = eval<ProjectInfo>("load_info()")
}
```

## Requirements and status

Linux, JDK 21 and Kotlin 2.1, plus the interpreters a task uses: Bash and
Python 3 for the examples here. The library is pre-1.0: expect API changes
between minor versions.

Build from source and depend on `kotlysh-core` from this checkout, for
example as a Gradle included build:

```kotlin
// settings.gradle.kts
includeBuild("../kotlysh-lib")

// build.gradle.kts
dependencies {
    implementation("com.kotlysh:kotlysh-core")
}
```

## Failures are explicit

A raw scriptlet never throws by itself, so shell-style branching stays ordinary
Kotlin. Append `.orThrow()` where a failed command should stop the task.

```kotlin
sh {
    if (!"git diff --quiet"().ok) println("local changes")

    val branch = "git branch --show-current"().orThrow().stdoutText
}
```

`orThrow()` throws `RuntimeCallException` for a nonzero status, a deadline, an
output limit or an interpreter exit. Its `execution` keeps the full result, and
the message names the status and the foreign error or stderr:
`sh scriptlet failed with exit code 128: fatal: not a git repository`.

## Typed values

In `py { }`, expressions return typed values and inputs travel as data,
separately from source. Printed output stays in stdout and stderr.

```kotlin
val total: Int = py {
    eval<Int>("sum(items)", "items" to value(listOf(2, 3, 5)))
}

val longest = py {
    "print('measuring')"()
    evaluate<String>("max(words, key=len)", "words" to value(listOf("sh", "python", "kotlin")))
}
// longest.value == "python"; longest.execution is that dispatch's RuntimeResult
```

Structured calls (`eval`, `evaluate` and `read`) throw `RuntimeCallException`
when the foreign request fails and `RuntimeDecodeException` (retaining the
completed `execution`) when the returned JSON does not match the Kotlin type.
Pass `json = Json { ignoreUnknownKeys = true }` to `py { }` / `node { }` (or
per call on `value`, `store`, `eval`, `evaluate` and `read`) to customize
serialization. Use `@Serializable` for your own types.

## Foreign objects stay where they live

`hold` keeps an arbitrary foreign object alive for the duration of a block, so
expensive state is built once and queried many times. `store` does the same for
Kotlin data, and `copy` transfers a JSON snapshot into another live session.
References are released when their block ends.

```kotlin
py {
    "import collections"().orThrow()
    hold("collections.Counter(words)", "words" to value(listOf("a", "b", "a", "c", "a"))) { counter ->
        val top = eval<String>("counter.most_common(1)[0][0]", "counter" to counter)
        val distinct = eval<Int>("len(counter)", "counter" to counter)
    }
}
```

See the [bridge guide](GUIDE.md#the-typed-bridge) for reference lifetimes,
number constraints and diagnostics.

## Data inside source

Prefer bindings. Where data must appear in a scriptlet, encode it as a complete
literal and place it outside existing quotes:

```kotlin
val text = "the shell's \$HOME #{raw}"
sh { "printf '%s' ${shLiteral(text)}"() }
py { "print(${pythonLiteral(text)}, end='')"() }
node { "process.stdout.write(${jsLiteral(text)})"() }
ruby { "STDOUT.write(${rubyLiteral(text)})"() }
```

## Concurrency, deadlines and one-shot commands

One session runs one dispatch at a time. Separate sessions run in parallel under
ordinary coroutines, and cancellation stops the interpreters they own.

```kotlin
coroutineScope {
    val tests = async { sh { "./gradlew test"(timeout = 10.minutes).orThrow() } }
    val answer = async { py { eval<Int>("6 * 7") } }
    tests.await(); answer.await()
}
```

Every dispatch takes `timeout` (30 seconds by default), `idleTimeout` and an
`output` sink for live lines. `launchSh` and `launchPy` start a session as a
`Job`. For a single command without a session:

```kotlin
val result = exec(listOf("git", "status", "--short"), cwd = repository)
```

## Deferred scriptlets

A scriptlet kept in a plain `String` is invisible to tooling. The `defer`
modifier keeps the `"code"()` form without running it (distinct from
`hold(expression) { ref -> }`, which retains a live foreign object), so
scriptlets stored in values, lists and maps still read and highlight as code.
Use `HeldScriptlet.sh { }` (or `.py`, `.node`, `.ruby`, `.forRuntime`) or the
`HeldScriptlet(spec, source)` constructor to declare scriptlets without
starting an interpreter process:

```kotlin
val probes = HeldScriptlet.sh {
    mapOf(
        "commits" to "git rev-list --count HEAD"(defer),
        "files" to "git ls-files | wc -l"(defer),
    )
}

sh {
    val commits = probes.getValue("commits")().orThrow().stdoutText
}
```

`"code"(defer)` also works inside any live runtime block and dispatches nothing.
Invoking the returned `HeldScriptlet` — with the same `timeout`, `idleTimeout`
and `output` options — runs it in the session where it is invoked. A deferred
scriptlet owns no session: it can run many times and in any session of the
runtime it was written for; another runtime refuses it.

## Polyglot by nature

Nothing in the DSL is specific to a language. `"code"()` is `String.invoke`
inside a runtime block, and a runtime is only a `RuntimeSpec`: the command that
starts an interpreter, plus a wrapper that makes it print a completion marker
after each scriptlet. Give Kotlysh that, and the same construct, sessions,
deadlines, cancellation and tracing apply to the new language.

```kotlin
val posix = RuntimeSpec(
    name = "posix",
    command = listOf("/bin/sh", "-s"),
    wrap = { script, marker ->
        val report = "printf '%s:%s\\n' '$marker' \"\$status\""
        "$script\nstatus=\$?; $report; $report >&2\n"
    },
)

val shell = runtime(posix) { "echo \"running in \$0\""().orThrow().stdoutText }
```

`sh` and `py` are built exactly this way, and so are the two other runtimes
that ship today: `node { }`, with the same typed bridge as Python, and
`ruby { }` for raw scriptlets. Adding a language is a spec, not a change to the
DSL.

## Session rules worth knowing

- An ordinary failure leaves the session usable, including a foreign exception
  or a malformed shell scriptlet (status 2).
- A timeout, an exceeded output limit, cancellation or an interpreter exit
  (`exit` in a shell scriptlet) closes the session; later dispatches fail.
- Avoid `set -e` / `set -euo pipefail` inside persistent `sh { }` sessions:
  with `errexit` enabled, any subsequent nonzero command causes Bash to exit
  mid-`eval` before emitting the completion marker (`processExited = true`),
  closing the session. Prefer `set -o pipefail` plus `.orThrow()` in Kotlin.
- Shell commands inherit an empty stdin. `cat`, `read` or `ssh` see end of
  input; supply input with a pipe, redirection or here-document.
- A scriptlet must finish its own background work, for example with `wait`.
- Captured output is bounded to 10,000 lines and 1,000,000 characters per
  dispatch; change it with `withRuntimeOutputLimits`.
- Multiline scriptlets have their common indentation removed. To avoid
  `${'$'}` escaping in multiline Bash or JavaScript literals, enable Kotlin
  multi-dollar string interpolation (`$$"""..."""`, available behind
  `-Xmulti-dollar-interpolation` on Kotlin 2.1 and enabled by default in
  Kotlin 2.2+).
- `kotlysh-native-sh` (`com.kotlysh.nativesh`) is a separate minimal
  Kotlin/Native POSIX shell and `nativeExec` module for Linux and Android: its
  `nativeSh { }` session API is synchronous (non-suspending) and supports raw
  shell scriptlets only (no Python/Node drivers or structured JSON bridge).

## Run the samples

```bash
./gradlew :kotlysh-samples:run                  # shell, Python and Node together
./gradlew :kotlysh-samples:runOrchestra -q      # a parallel polyglot repository survey, charted from its own trace
./gradlew :kotlysh-samples:runHotspots -q       # rank repository files by size and churn
```

## Build and test

```bash
./gradlew :kotlysh-core:test :kotlysh-samples:test
```

Gradle must run on JDK 21 for the default Kotlin 2.1 build; set `JAVA_HOME`
when the system JDK is newer. To build on a newer JDK instead, select a matching
compiler and toolchain:

```bash
KOTLYSH_KOTLIN_VERSION=2.4.21 KOTLYSH_JVM_TOOLCHAIN=25 ./gradlew check
```

The core tests start real interpreters and need Bash, Python 3, Node and Ruby.

## Documentation

- [Step-by-step tour](GUIDE.md#a-tour-one-step-at-a-time)
- [API reference](GUIDE.md#reference)
- [Structured bridge](GUIDE.md#the-typed-bridge)
- [Runtime tracing](GUIDE.md#tracing)
- [Architecture](GUIDE.md#architecture)

## License

Apache License 2.0. See [LICENSE](LICENSE).
