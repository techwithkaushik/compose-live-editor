package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.nio.file.Files

class ResourceApkBuilder(
    private val dependencies: DependencyManager,
    private val compiler: Aapt2Compiler,
    private val platforms: AndroidJarProvider,
    private val assetMerger: AssetMerger = AssetMerger()
) {
    data class Request(
        val resourceDirectory: File,
        val manifest: File,
        val assets: File? = null,
        val mavenDependencies: List<MavenDependencyResolver.Dependency> = emptyList(),
        val localLibraries: List<File> = emptyList(),
        val compileSdk: Int = 36,
        val minSdk: Int = 26,
        val targetSdk: Int = 36,
        val offline: Boolean = false
    )

    data class Result(
        val directory: File,
        val resourceApk: File,
        val generatedSources: File,
        val classpath: List<File>,
        val libraryManifests: List<File>,
        val nativeLibraries: List<File>
    )

    /** The supplied manifest must already contain any required library declarations. */
    fun build(request: Request, workspace: File): Result {
        require(workspace.isDirectory)
        require(request.resourceDirectory.isDirectory)
        require(request.manifest.isFile)
        require(request.minSdk <= request.targetSdk && request.targetSdk <= request.compileSdk)
        val platform = platforms.requirePlatform(request.compileSdk)
        val directory = Files.createTempDirectory(workspace.toPath(), "resource-build-").toFile()
        try {
            val libraries = dependencies.prepare(
                request.mavenDependencies, request.localLibraries, directory, request.offline
            )
            val application = compiler.compile(
                request.resourceDirectory, File(directory, "application.zip"), directory
            )
            val assetInputs = libraries.assets + listOfNotNull(request.assets)
            val assets = if (assetInputs.isEmpty()) null else
                assetMerger.merge(assetInputs, File(directory, "assets"))
            val sources = File(directory, "generated")
            val apk = compiler.link(
                Aapt2Compiler.LinkRequest(
                    androidJar = platform,
                    manifest = request.manifest,
                    compiledResources = libraries.compiledResources + application,
                    outputApk = File(directory, "resources.apk"),
                    generatedSources = sources,
                    minSdk = request.minSdk,
                    targetSdk = request.targetSdk,
                    extraPackages = libraries.resourcePackages,
                    assets = assets
                ), directory
            )
            return Result(directory, apk, sources, libraries.jars,
                libraries.manifests, libraries.nativeLibraries)
        } catch (e: Exception) {
            directory.deleteRecursively()
            throw e
        }
    }
}
