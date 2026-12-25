package com.techwithkaushik.composeliveeditor.editor

import java.io.File

object ResourceModuleIndex {
    data class Module(val path: String, val directory: File, val namespace: String?, val dependencies: Set<String>)
    data class Graph(val modules: Map<String, Module>) {
        fun owner(file: File): Module? = modules.values.filter {
            file.canonicalFile.toPath().startsWith(it.directory.toPath())
        }.maxByOrNull { it.directory.toPath().nameCount }
        fun consumers(path: String): Set<String> {
            require(path in modules)
            val result = mutableSetOf(path)
            do {
                val previous = result.size
                modules.values.filter { it.dependencies.any(result::contains) }.forEach { result.add(it.path) }
            } while (result.size != previous)
            return result
        }
    }
    fun discover(workspace: File): Graph {
        val root = workspace.canonicalFile
        val settings = listOf(File(root,"settings.gradle.kts"), File(root,"settings.gradle")).firstOrNull { it.isFile }
            ?: error("Gradle settings required for module indexing")
        require(settings.length() <= 1024*1024) { "Settings file too large" }
        val script = settings.readText()
        require(!Regex("""\b(?:projectDir|includeBuild)\b""").containsMatchIn(script)) { "Custom module paths or composite builds require Gradle model resolution" }
        val paths = linkedSetOf(":")
        Regex("""(?m)^\s*include\s*(?:\(([^)]*)\)|([^\r\n]+))""").findAll(script).forEach { match ->
            val args = match.groupValues[1].ifEmpty { match.groupValues[2] }
            Regex("""["'](:[A-Za-z0-9_-]+(?::[A-Za-z0-9_-]+)*)["']""").findAll(args).forEach { paths.add(it.groupValues[1]) }
        }
        require(paths.size <= 256) { "Module count exceeds index limit" }
        val modules = linkedMapOf<String, Module>()
        for (path in paths) {
            val directory = if (path == ":") root else File(root,path.removePrefix(":").replace(':','/')).canonicalFile
            require(directory.toPath().startsWith(root.toPath())) { "Module escapes workspace" }
            val build = listOf(File(directory,"build.gradle.kts"),File(directory,"build.gradle")).firstOrNull { it.isFile } ?: continue
            require(build.length() <= 1024*1024) { "Build script too large" }
            val content = build.readText()
            val manifest = File(directory,"src/main/AndroidManifest.xml")
            val namespace = Regex("""\bnamespace\s*(?:=\s*)?["']([\w.]+)["']""").find(content)?.groupValues?.get(1)
                ?: manifest.takeIf { it.isFile && it.length() <= 1024*1024 }?.readText()?.let {
                    Regex("""<manifest\b[^<>]*\bpackage\s*=\s*["']([\w.]+)["']""").find(it)?.groupValues?.get(1)
                }
            val dependencies = Regex("""\bproject\s*\(\s*(?:path\s*[:=]\s*)?["'](:[A-Za-z0-9_:-]+)["']\s*\)""")
                .findAll(content).map { it.groupValues[1] }.toSet()
            modules[path] = Module(path,directory,namespace,dependencies)
        }
        require(modules.values.all { module -> module.dependencies.all { it in modules } }) { "Unresolved project dependency" }
        return Graph(modules)
    }
}
