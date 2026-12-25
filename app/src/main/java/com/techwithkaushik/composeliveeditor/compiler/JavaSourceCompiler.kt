package com.techwithkaushik.composeliveeditor.compiler

import org.eclipse.jdt.internal.compiler.batch.Main
import java.io.File
import java.io.IOException
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class JavaSourceCompiler {
    data class Result(val jar: File, val diagnostics: String)

    /** Compiles Java 8 sources against Android platform stubs, without annotation processors. */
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
            root.walkTopDown().filter { it.isFile && it.extension == "java" }.toList()
        }.map { it.canonicalFile }.distinct().sortedBy { it.path }
        require(sources.isNotEmpty()) { "No Java sources found" }
        val directory = Files.createTempDirectory(workspace.toPath(), "java-").toFile()
        try {
            val classes = File(directory, "classes").apply { mkdirs() }
            val log = StringWriter()
            val writer = PrintWriter(log)
            val args = mutableListOf(
                "-source", "1.8", "-target", "1.8",
                "-encoding", "UTF-8", "-proc:none",
                "-bootclasspath", androidJar.absolutePath,
                "-d", classes.absolutePath
            )
            if (classpath.isNotEmpty()) {
                args.addAll(listOf("-classpath", classpath.joinToString(File.pathSeparator) { it.absolutePath }))
            }
            args.addAll(sources.map { it.absolutePath })
            val success = Main(writer, writer, false, null, null).compile(args.toTypedArray())
            writer.flush()
            if (!success) throw IOException("Java compilation failed:\n$log")
            val jar = File(directory, "program.jar")
            val compiled = classes.walkTopDown().filter { it.isFile && it.extension == "class" }
                .sortedBy { it.relativeTo(classes).invariantSeparatorsPath }.toList()
            check(compiled.isNotEmpty()) { "ECJ generated no class files" }
            JarOutputStream(jar.outputStream().buffered()).use { output ->
                for (file in compiled) {
                    val entry = JarEntry(file.relativeTo(classes).invariantSeparatorsPath)
                    entry.time = 0L
                    output.putNextEntry(entry)
                    file.inputStream().use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
            return Result(jar, log.toString())
        } catch (failure: Exception) {
            directory.deleteRecursively()
            throw failure
        }
    }
}
