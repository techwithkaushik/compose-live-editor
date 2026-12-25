package com.techwithkaushik.composeliveeditor.compiler

import java.io.File

/** Conventional single-line TOML entries, not a full TOML parser. */
class PreviewVersionCatalog(file: File) {
    private val versions = linkedMapOf<String, String>()
    private val libraries = linkedMapOf<String, String>()
    private val bundles = linkedMapOf<String, String>()

    init {
        var section = ""
        file.forEachLine { raw ->
            val line = raw.trim()
            if (line.startsWith("[") && line.endsWith("]")) section = line.substring(1, line.length - 1)
            else if (line.isNotEmpty() && !line.startsWith("#") && '=' in line) {
                val key = line.substringBefore('=').trim().trim('"', '\'')
                val value = line.substringAfter('=').trim()
                when (section) {
                    "versions" -> versions[key] = quoted(value) ?: ""
                    "libraries" -> libraries[normalize(key)] = value
                    "bundles" -> bundles[normalize(key)] = value
                }
            }
        }
    }

    private fun normalize(key: String) = key.replace('-', '.').replace('_', '.')
    private fun quoted(value: String): String? =
        Regex("""^["']([^"']+)["']""").find(value)?.groupValues?.get(1)

    private fun field(value: String, key: String): String? =
        Regex("""(?:^|[,{]\s*)""" + Regex.escape(key) + """\s*=\s*["']([^"']+)["']""")
            .find(value)?.groupValues?.get(1)

    fun resolve(alias: String): MavenDependencyResolver.Dependency {
        val value = libraries[normalize(alias)] ?: error("Unknown version catalog library: $alias")
        val coordinate = quoted(value) ?: run {
            val module = field(value, "module") ?: listOf(
                field(value, "group") ?: error("Missing group for $alias"),
                field(value, "name") ?: error("Missing name for $alias")
            ).joinToString(":")
            val version = field(value, "version") ?: field(value, "version.ref")?.let { versions[it] }
            "$module:${version ?: "PREVIEW_MANAGED_VERSION"}"
        }
        val parts = coordinate.split(':')
        require(parts.size in 2..3) { "Invalid catalog coordinate: $coordinate" }
        return MavenDependencyResolver.Dependency(MavenArtifactCache.Coordinate(parts[0], parts[1], parts.getOrElse(2) { "PREVIEW_MANAGED_VERSION" }))
    }

    fun dependencies(script: String): List<MavenDependencyResolver.Dependency> =
        Regex("""\b(?:implementation|api|runtimeOnly)\s*\(?\s*(?:(platform|enforcedPlatform)\s*\(\s*)?libs\.([A-Za-z0-9_.]+)""")
            .findAll(script).flatMap { match ->
                val platform = match.groupValues[1].ifEmpty { null }
                val alias = match.groupValues[2]
                if (alias.startsWith("bundles.")) {
                    val bundle = bundles[alias.removePrefix("bundles.")] ?: error("Unknown catalog bundle: $alias")
                    Regex("""["']([^"']+)["']""").findAll(bundle).map { resolve(it.groupValues[1]) }
                } else sequenceOf(resolve(alias).let { if (platform == null) it else it.copy(type = platform) })
            }.distinct().toList()
}
