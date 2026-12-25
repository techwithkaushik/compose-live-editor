package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class PreviewProjectDiscovery {
    data class Project(
        val main: File,
        val manifest: File,
        val packageName: String,
        val sources: List<File>,
        val assets: File?,
        val libraries: List<File>,
        val dependencies: List<MavenDependencyResolver.Dependency>,
        val modules: List<Project> = emptyList()
    )

    fun discover(layout: File?, workspace: File): Project? = discover(layout, workspace, linkedSetOf())

    private fun discover(layout: File?, workspace: File, active: MutableSet<File>): Project? {
        val boundary = workspace.canonicalFile
        var current = layout?.canonicalFile?.parentFile
        while (current != null && current.toPath().startsWith(boundary.toPath())) {
            val main = current
            val manifest = File(main, "AndroidManifest.xml")
            if (manifest.isFile && File(main, "res").isDirectory) {
                val module = if (main.name == "main" && main.parentFile?.name == "src")
                    main.parentFile!!.parentFile!! else main
                check(active.add(module.canonicalFile)) { "Circular project dependency: $module" }
                try {
                val gradle = listOf("build.gradle.kts", "build.gradle").map { File(module, it) }.firstOrNull { it.isFile }
                val script = gradle?.readText().orEmpty()
                val factory = DocumentBuilderFactory.newInstance()
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                val manifestPackage = factory.newDocumentBuilder().parse(manifest).documentElement.getAttribute("package")
                val namespace = Regex("""\bnamespace\s*(?:=\s*)?["']([^"']+)["']""").find(script)?.groupValues?.get(1)
                val pkg = namespace ?: manifestPackage
                require(pkg.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*"))) { "Android module namespace is missing or invalid" }
                val coordinates = Regex("""\b(?:implementation|api|runtimeOnly)\s*\(?\s*(?:(platform|enforcedPlatform)\s*\(\s*)?["']([A-Za-z0-9_.-]+):([A-Za-z0-9_.-]+)(?::([A-Za-z0-9_.+-]+))?["']""")
                    .findAll(script).map { match ->
                        val (_, platform, group, artifact, version) = match.groupValues
                        require(platform.isEmpty() || version.isNotEmpty()) { "Platform requires a version" }
                        MavenDependencyResolver.Dependency(
                            MavenArtifactCache.Coordinate(group, artifact, version.ifEmpty { "PREVIEW_MANAGED_VERSION" }),
                            type = platform.ifEmpty { null }
                        )
                    }.distinct().toList()
                val catalog = generateSequence(module.canonicalFile) { it.parentFile }
                    .takeWhile { it.toPath().startsWith(boundary.toPath()) }
                    .map { File(it, "gradle/libs.versions.toml") }
                    .firstOrNull { it.isFile }
                val catalogDependencies = catalog?.let { PreviewVersionCatalog(it).dependencies(script) }.orEmpty()
                val projectRoot = generateSequence(module.canonicalFile) { it.parentFile }
                    .takeWhile { it.toPath().startsWith(boundary.toPath()) }
                    .firstOrNull { File(it, "settings.gradle").isFile || File(it, "settings.gradle.kts").isFile }
                    ?: boundary
                val modules = Regex("""\b(?:implementation|api|runtimeOnly)\s*\(?\s*project\s*\(\s*["'](:[A-Za-z0-9_:-]+)["']""")
                    .findAll(script).map { match ->
                        val path = match.groupValues[1].trimStart(':').replace(':', '/')
                        val target = File(projectRoot, path).canonicalFile
                        require(target.toPath().startsWith(projectRoot.toPath())) { "Invalid module path" }
                        val sourceSet = File(target, "src/main")
                        require(File(sourceSet, "AndroidManifest.xml").isFile) { "Missing Android library module: $path" }
                        discover(File(sourceSet, "AndroidManifest.xml"), workspace, active)
                            ?: error("Unsupported Android module: $path")
                    }.distinctBy { it.main }.toList()
                return Project(main, manifest, pkg,
                    listOf(File(main, "java"), File(main, "kotlin")).filter { it.isDirectory },
                    File(main, "assets").takeIf { it.isDirectory },
                    File(module, "libs").listFiles().orEmpty().filter { it.isFile && it.extension in setOf("aar", "jar") },
                    (coordinates + catalogDependencies).distinct(), modules)
                } finally { active.remove(module.canonicalFile) }
            }
            current = main.parentFile
        }
        return null
    }
}
