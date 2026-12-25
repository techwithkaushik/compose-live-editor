package com.techwithkaushik.composeliveeditor.compiler

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Blocking API: invoke on a background dispatcher. */
class NativeToolRunner(context: Context) {
    private val nativeDir = File(context.applicationInfo.nativeLibraryDir)

    data class Result(val exitCode: Int, val output: String) {
        fun requireSuccess(): Result {
            if (exitCode != 0) throw IOException("Native tool failed ($exitCode):\n$output")
            return this
        }
    }

    fun aapt2(arguments: List<String>, directory: File, timeoutSeconds: Long = 120): Result {
        require(timeoutSeconds > 0)
        require(directory.isDirectory)
        val executable = File(nativeDir, "libaapt2.so")
        if (!executable.isFile || !executable.canExecute()) {
            throw IOException("AAPT2 is unavailable for this installed ABI: $executable")
        }
        val process = ProcessBuilder(listOf(executable.absolutePath) + arguments)
            .directory(directory)
            .redirectErrorStream(true)
            .apply { environment()["TMPDIR"] = directory.absolutePath }
            .start()
        val output = StringBuffer()
        val reader = thread(isDaemon = true, name = "preview-tool-output") {
            try {
                process.inputStream.bufferedReader().use { stream ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        val remaining = 262144 - output.length
                        if (remaining > 0) output.append(buffer, 0, minOf(count, remaining))
                    }
                }
            } catch (_: IOException) {
                // Process termination may close the pipe.
            }
        }
        try {
            process.outputStream.close()
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw IOException("AAPT2 timed out after $timeoutSeconds seconds")
            }
            reader.join(2000)
            return Result(process.exitValue(), output.toString())
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.inputStream.close()
        }
    }
}
