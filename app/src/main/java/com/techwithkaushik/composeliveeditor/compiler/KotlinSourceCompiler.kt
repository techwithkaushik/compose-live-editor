package com.techwithkaushik.composeliveeditor.compiler

import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.jetbrains.kotlin.cli.common.ExitCode
import java.io.File
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files

/** Plain Kotlin JVM compiler for custom Views, not Compose-transformed code. */
class KotlinSourceCompiler {
    data class Result(val jar: File, val diagnostics: String)

    fun compile(
        sourceDirectories: List<File>,
        androidJar: File,
        classpath: List<File>,
        workspace: File
    ): Result {
        require(androidJar.isFile && workspace.isDirectory)
        require(sourceDirectories.all { it.isDirectory })
        require(classpath.all { it.isFile })
        val sources = sourceDirectories.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList()
        }.map { it.canonicalFile }.distinct().sortedBy { it.path }
        require(sources.any { it.extension == "kt" }) { "No Kotlin sources found" }
        val directory = Files.createTempDirectory(workspace.toPath(), "kotlin-").toFile()
        try {
            val jar = File(directory, "program.jar")
            val args = mutableListOf(
                "-no-jdk", "-no-stdlib", "-no-reflect",
                "-jvm-target", "1.8",
                "-classpath", (listOf(androidJar) + classpath).distinct()
                    .joinToString(File.pathSeparator) { it.absolutePath },
                "-d", jar.absolutePath
            )
            args.addAll(sources.map { it.absolutePath })
            val output = ByteArrayOutputStream()
            val exit = PrintStream(output, true, "UTF-8").use { stream ->
                synchronized(compilerLock) {
                    K2JVMCompiler().exec(stream, *args.toTypedArray())
                }
            }
            val diagnostics = output.toString("UTF-8")
            if (exit != ExitCode.OK) throw IOException("Kotlin compilation failed ($exit):\n$diagnostics")
            check(jar.isFile && jar.length() > 0) { "Kotlin compiler produced no program JAR" }
            return Result(jar, diagnostics)
        } catch (failure: Exception) {
            directory.deleteRecursively()
            throw failure
        }
    }

    private companion object {
        val compilerLock = Any()
    }
}
