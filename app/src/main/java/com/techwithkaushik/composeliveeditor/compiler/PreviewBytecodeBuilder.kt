package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.nio.file.Files

class PreviewBytecodeBuilder(
    private val javaCompiler: JavaSourceCompiler = JavaSourceCompiler(),
    private val kotlinCompiler: KotlinSourceCompiler = KotlinSourceCompiler(),
    private val dexCompiler: D8Compiler = D8Compiler()
) {
    data class Request(
        val sourceDirectories: List<File>,
        val resources: ResourceApkBuilder.Result,
        val androidJar: File,
        val kotlinLibraries: List<File> = emptyList(),
        val hostClasspath: List<File> = emptyList(),
        val minSdk: Int = 26
    )
    data class Result(val directory: File, val dexFiles: List<File>, val diagnostics: List<String>)

    fun build(request: Request, workspace: File): Result {
        require(workspace.isDirectory && request.androidJar.isFile)
        val roots = (request.sourceDirectories + request.resources.generatedSources)
            .map { it.canonicalFile }.distinct()
        require(roots.all { it.isDirectory })
        val sources = roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList()
        }
        val programLibraries = (request.resources.classpath + request.kotlinLibraries)
            .map { it.canonicalFile }.distinct()
        val host = request.hostClasspath.map { it.canonicalFile }.distinct()
        require(programLibraries.all { it.isFile } && host.all { it.isFile })
        require(programLibraries.none { it in host }) { "Library cannot be both program and host classpath" }
        val directory = Files.createTempDirectory(workspace.toPath(), "bytecode-").toFile()
        try {
            val generated = mutableListOf<File>()
            val diagnostics = mutableListOf<String>()
            val classpath = programLibraries + host
            if (sources.any { it.extension == "kt" }) {
                val result = kotlinCompiler.compile(roots, request.androidJar, classpath, directory)
                generated.add(result.jar)
                diagnostics.add(result.diagnostics)
            }
            if (sources.any { it.extension == "java" }) {
                val result = javaCompiler.compile(roots, request.androidJar, classpath + generated, directory)
                generated.add(result.jar)
                diagnostics.add(result.diagnostics)
            }
            val program = generated + programLibraries
            val dex = if (program.isEmpty()) emptyList() else dexCompiler.compile(
                program, request.androidJar, request.minSdk, directory, host
            )
            return Result(directory, dex, diagnostics.filter { it.isNotBlank() })
        } catch (failure: Exception) {
            directory.deleteRecursively()
            throw failure
        }
    }
}
