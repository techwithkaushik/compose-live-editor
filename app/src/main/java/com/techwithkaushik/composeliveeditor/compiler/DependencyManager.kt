package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory

/** Prepares library inputs in an isolated, fresh build directory. */
class DependencyManager(
    private val resolver: MavenDependencyResolver,
    private val compiler: Aapt2Compiler,
    private val extractor: AarExtractor = AarExtractor()
) {
    data class Prepared(
        val jars: List<File>,
        val compiledResources: List<File>,
        val manifests: List<File>,
        val resourcePackages: List<String>,
        val assets: List<File>,
        val nativeLibraries: List<File>
    )

    fun prepare(
        dependencies: List<MavenDependencyResolver.Dependency>,
        localLibraries: List<File>,
        workDir: File,
        offline: Boolean = false
    ): Prepared {
        require(workDir.isDirectory)
        val resolved = resolver.resolve(dependencies, offline)
        val inputs = (resolved.asReversed().map { it.file } + localLibraries)
            .map { it.canonicalFile }.distinct()
        val jars = mutableListOf<File>()
        val resources = mutableListOf<File>()
        val manifests = mutableListOf<File>()
        val packages = linkedSetOf<String>()
        val assets = mutableListOf<File>()
        val native = mutableListOf<File>()
        val staging = java.nio.file.Files.createTempDirectory(workDir.toPath(), "libraries-").toFile()
        try {
            inputs.forEachIndexed { index, file ->
                require(file.isFile) { "Missing library: $file" }
                when (file.extension.lowercase()) {
                    "jar" -> jars.add(file)
                    "aar" -> {
                        val library = extractor.extract(file, File(staging, "aar-$index"))
                        jars.addAll(library.jars)
                        manifests.add(library.manifest)
                        packages.add(manifestPackage(library.manifest))
                        library.resources?.let {
                            resources.add(compiler.compile(it, File(staging, "res-$index.zip"), staging))
                        }
                        library.assets?.let { assets.add(it) }
                        library.nativeLibraries?.let { native.add(it) }
                    }
                    else -> throw IOException("Unsupported library: $file")
                }
            }
            return Prepared(jars.distinct(), resources, manifests, packages.toList(), assets, native)
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
    }

    private fun manifestPackage(file: File): String {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        val root = factory.newDocumentBuilder().parse(file).documentElement
        val name = root.getAttribute("package")
        if (!name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*"))) {
            throw IOException("Invalid or missing library resource package: $file")
        }
        return name
    }
}
