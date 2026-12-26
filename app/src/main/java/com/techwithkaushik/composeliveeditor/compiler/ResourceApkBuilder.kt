package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.nio.file.Files

class ResourceApkBuilder(
    private val dependencies: DependencyManager,
    private val compiler: Aapt2Compiler,
    private val platforms: AndroidJarProvider,
    private val assetMerger: AssetMerger = AssetMerger(),
    private val manifestMerger: PreviewManifestMerger = PreviewManifestMerger()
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
        val offline: Boolean = false,
        val manifestPlaceholders: Map<String, String> = emptyMap(),
        val includeKotlinStdlib: Boolean = false,
        val projectModules: List<PreviewProjectDiscovery.Project> = emptyList(),
        val resourceOverlays: List<File> = emptyList(),
        val assetOverlays: List<File> = emptyList(),
        val manifestOverlays: List<File> = emptyList()
    )

    data class Result(
        val directory: File,
        val resourceApk: File,
        val generatedSources: File,
        val classpath: List<File>,
        val libraryManifests: List<File>,
        val nativeLibraries: List<File>
    )

    fun build(request: Request, workspace: File): Result {
        require(workspace.isDirectory)
        require(request.resourceDirectory.isDirectory)
        require(request.manifest.isFile)
        require(request.minSdk <= request.targetSdk && request.targetSdk <= request.compileSdk)
        val platform = platforms.requirePlatform(request.compileSdk)
        val directory = Files.createTempDirectory(workspace.toPath(), "resource-build-").toFile()
        try {
            val roots = request.mavenDependencies.toMutableList()
            if (request.includeKotlinStdlib && roots.none {
                    it.coordinate.group == "org.jetbrains.kotlin" && it.coordinate.artifact == "kotlin-stdlib"
                }) {
                roots.add(MavenDependencyResolver.Dependency(
                    MavenArtifactCache.Coordinate("org.jetbrains.kotlin", "kotlin-stdlib", "2.3.10")
                ))
            }
            val libraries = dependencies.prepare(
                roots, request.localLibraries, directory, request.offline
            )
            val moduleManifests = request.projectModules.mapIndexed { index, module ->
                val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                val document = factory.newDocumentBuilder().parse(module.manifest)
                document.documentElement.setAttribute("package", module.packageName)
                File(directory, "module-$index.xml").also {
                    javax.xml.transform.TransformerFactory.newInstance().newTransformer().transform(
                        javax.xml.transform.dom.DOMSource(document), javax.xml.transform.stream.StreamResult(it))
                }
            }
            val moduleResources = request.projectModules.mapIndexedNotNull { index, module ->
                val res = File(module.main, "res")
                if (res.isDirectory && res.walkTopDown().any { it.isFile })
                    compiler.compile(res, File(directory, "module-$index.zip"), directory)
                else null
            }
            var primaryManifest = request.manifest
            request.manifestOverlays.forEachIndexed { index, overlay ->
                primaryManifest = manifestMerger.merge(overlay, listOf(primaryManifest), File(directory, "variant-manifest-$index.xml"), request.manifestPlaceholders, request.minSdk, request.targetSdk)
            }
            val mergedManifest = manifestMerger.merge(
                primaryManifest, moduleManifests.reversed() + libraries.manifests, File(directory, "AndroidManifest.xml"),
                request.manifestPlaceholders, request.minSdk, request.targetSdk
            )
            val application = compiler.compile(
                request.resourceDirectory, File(directory, "application.zip"), directory
            )
            val overlays = request.resourceOverlays.mapIndexed { index, res ->
                compiler.compile(res, File(directory, "variant-$index.zip"), directory)
            }
            val assetInputs = libraries.assets + request.projectModules.mapNotNull { it.assets } + listOfNotNull(request.assets) + request.assetOverlays
            val assets = if (assetInputs.isEmpty()) null else
                assetMerger.merge(assetInputs, File(directory, "assets"))
            val sources = File(directory, "generated")
            val apk = compiler.link(
                Aapt2Compiler.LinkRequest(
                    androidJar = platform,
                    manifest = mergedManifest,
                    compiledResources = libraries.compiledResources + moduleResources + application + overlays,
                    outputApk = File(directory, "resources.apk"),
                    generatedSources = sources,
                    minSdk = request.minSdk,
                    targetSdk = request.targetSdk,
                    extraPackages = libraries.resourcePackages + request.projectModules.map { it.packageName },
                    assets = assets
                ), directory
            )
            return Result(directory, apk, sources, libraries.jars,
                libraries.manifests + moduleManifests, libraries.nativeLibraries)
        } catch (e: Exception) {
            directory.deleteRecursively()
            throw e
        }
    }
}
