package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.io.IOException

/** Compiles real Android resources. Call off the main thread. */
class Aapt2Compiler(private val runner: NativeToolRunner) {
    fun version(workDir: File): String =
        runner.aapt2(listOf("version"), workDir).requireSuccess().output.trim()

    fun compile(resourceDir: File, output: File, workDir: File): File {
        require(resourceDir.isDirectory) { "Missing resources: $resourceDir" }
        output.parentFile?.mkdirs()
        if (output.exists() && !output.delete()) throw IOException("Cannot replace $output")
        runner.aapt2(
            listOf("compile", "--dir", resourceDir.absolutePath, "-o", output.absolutePath),
            workDir
        ).requireSuccess()
        check(output.isFile) { "AAPT2 did not produce $output" }
        return output
    }

    data class LinkRequest(
        val androidJar: File,
        val manifest: File,
        val compiledResources: List<File>,
        val outputApk: File,
        val generatedSources: File,
        val minSdk: Int,
        val targetSdk: Int,
        val extraPackages: List<String> = emptyList(),
        val assets: File? = null
    )

    fun link(request: LinkRequest, workDir: File): File {
        require(request.androidJar.isFile)
        require(request.manifest.isFile)
        require(request.compiledResources.isNotEmpty())
        require(request.compiledResources.all { it.isFile })
        require(request.minSdk > 0 && request.targetSdk >= request.minSdk)
        request.generatedSources.mkdirs()
        request.outputApk.parentFile?.mkdirs()
        if (request.outputApk.exists() && !request.outputApk.delete()) {
            throw IOException("Cannot replace ${request.outputApk}")
        }
        val args = mutableListOf(
            "link", "-I", request.androidJar.absolutePath,
            "--manifest", request.manifest.absolutePath,
            "--java", request.generatedSources.absolutePath,
            "--min-sdk-version", request.minSdk.toString(),
            "--target-sdk-version", request.targetSdk.toString(),
            "--auto-add-overlay",
            "-o", request.outputApk.absolutePath
        )
        if (request.extraPackages.isNotEmpty()) {
            args.addAll(listOf("--extra-packages", request.extraPackages.distinct().joinToString(":")))
        }
        request.assets?.let {
            require(it.isDirectory)
            args.addAll(listOf("-A", it.absolutePath))
        }
        // Dependency archives first, application resources last (highest priority).
        request.compiledResources.forEach { args.addAll(listOf("-R", it.absolutePath)) }
        runner.aapt2(args, workDir).requireSuccess()
        check(request.outputApk.isFile) { "AAPT2 did not produce the resource APK" }
        return request.outputApk
    }
}
