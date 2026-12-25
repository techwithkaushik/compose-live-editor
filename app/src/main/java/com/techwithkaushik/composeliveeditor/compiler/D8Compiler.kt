package com.techwithkaushik.composeliveeditor.compiler

import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import java.io.File
import java.nio.file.Files

class D8Compiler : AndroidDexBackend {
    override val backendId = "official-d8"

    fun compile(
        program: List<File>,
        androidJar: File,
        minSdk: Int,
        workspace: File,
        classpath: List<File> = emptyList()
    ): List<File> {
        require(program.isNotEmpty() && program.all { it.isFile })
        require(classpath.all { it.isFile })
        require(androidJar.isFile && workspace.isDirectory)
        require(minSdk >= 26)
        val output = Files.createTempDirectory(workspace.toPath(), "dex-").toFile()
        try {
            val command = D8Command.builder()
                .addProgramFiles(program.distinct().map { it.toPath() })
                .addLibraryFiles(androidJar.toPath())
                .setMinApiLevel(minSdk)
                .setOutput(output.toPath(), OutputMode.DexIndexed)
            if (classpath.isNotEmpty()) {
                command.addClasspathFiles(classpath.distinct().map { it.toPath() })
            }
            D8.run(command.build())
            val files = output.listFiles()?.filter {
                it.isFile && it.name.matches(Regex("classes([0-9]+)?\\.dex"))
            }?.sortedBy { it.nameWithoutExtension.removePrefix("classes").toIntOrNull() ?: 1 }.orEmpty()
            check(files.isNotEmpty()) { "D8 did not generate DEX files" }
            return files
        } catch (failure: Exception) {
            output.deleteRecursively()
            throw failure
        }
    }

    override fun convert(input: KotlinCompilerArtifact, request: DexCompilationRequest): DexCompilationResult {
        return try {
            request.outputDirectory.mkdirs()
            val dex = compile(listOf(input.programJar), request.androidJar, request.minSdk, request.outputDirectory)
            DexCompilationResult.Success(DexArtifact(dex, input.previewClassName))
        } catch (failure: Exception) {
            DexCompilationResult.Failure(listOf(CompilerDiagnostic(
                failure.message ?: failure.javaClass.simpleName
            )))
        }
    }
}
