package com.minosuko.kitsunebox.ui

import com.minosuko.kitsunebox.core.Shell
import com.minosuko.kitsunebox.core.ShellResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.TimeUnit

/** Use the root manager's global mount namespace when its `su` supports it. */
internal class WebUiShell {
    private val prefix by lazy {
        listOf(listOf("su", "-mm", "-c"), listOf("su", "--mount-master", "-c"), listOf("su", "-M", "-c"))
            .firstOrNull { candidate ->
                val probe = runBlocking {
                    Shell.exec((candidate + "id -u").toTypedArray(), timeoutMs = 4_000)
                }
                probe.ok && probe.out.trim() == "0"
            } ?: listOf("su", "-c")
    }

    private fun command(script: String): Array<String> =
        (prefix + ("export PATH=\"\$PATH:/system_ext/bin:/vendor/bin\"\n" + script)).toTypedArray()

    suspend fun exec(script: String): ShellResult =
        Shell.exec(command(script), timeoutMs = TIMEOUT_MS, sensitive = true)

    suspend fun spawn(script: String, onLine: (stream: String, line: String) -> Unit): ShellResult {
        return try {
            val process = runInterruptible(Dispatchers.IO) { ProcessBuilder(*command(script)).start() }
            val errors = StringBuilder()
            var finished = false
            try {
                coroutineScope {
                    process.outputStream.close()
                    launch(Dispatchers.IO) {
                        process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            lines.forEach { onLine("stdout", it) }
                        }
                    }
                    launch(Dispatchers.IO) {
                        process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            lines.forEach { line ->
                                if (errors.length < 16_384) errors.appendLine(line.take(16_384 - errors.length))
                                onLine("stderr", line)
                            }
                        }
                    }
                    try {
                        finished = runInterruptible(Dispatchers.IO) {
                            process.waitFor(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        }
                    } finally {
                        if (!finished) {
                            process.destroyForcibly()
                        }
                    }
                }
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
            ShellResult(
                code = if (finished) process.exitValue() else -1,
                out = "",
                err = errors.toString().trimEnd(),
                timedOut = !finished,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ShellResult(-2, "", failure.message.orEmpty())
        }
    }

    private companion object {
        const val TIMEOUT_MS = 90_000L
    }
}
