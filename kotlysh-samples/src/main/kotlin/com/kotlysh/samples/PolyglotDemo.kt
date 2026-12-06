package com.kotlysh.samples

import com.kotlysh.core.eval
import com.kotlysh.core.node
import com.kotlysh.core.orThrow
import com.kotlysh.core.py
import com.kotlysh.core.sh
import kotlinx.coroutines.runBlocking
import java.io.IOException

fun main(): Unit = runBlocking {
    val (projectRoot, fileCount) = sh {
        val root = "pwd"().orThrow().stdoutText
        val count = "find . -type f | wc -l"().orThrow().stdoutText.trim().toInt()
        root to count
    }

    val pythonSummary = py {
        eval<String>(
            "f'{root} has {count} files'",
            "root" to value(projectRoot),
            "count" to value(fileCount),
        )
    }

    println(pythonSummary)

    try {
        val nodeLine = node {
            eval<String>(
                "`node saw ${'$'}{summary.length} characters from python`",
                "summary" to value(pythonSummary),
            )
        }
        println(nodeLine)
    } catch (error: IOException) {
        println("node runtime I/O unavailable: ${error.message}; shell and python sample completed")
    }
}
