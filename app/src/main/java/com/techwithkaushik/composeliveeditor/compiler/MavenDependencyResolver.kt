package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Resolves fixed-version Maven dependencies using nearest-first mediation. */
class MavenDependencyResolver(private val cache: MavenArtifactCache) {
    data class Dependency(
        val coordinate: MavenArtifactCache.Coordinate,
        val type: String? = null,
        val exclusions: Set<String> = emptySet()
    )
    data class Artifact(val coordinate: MavenArtifactCache.Coordinate, val type: String, val file: File)
    private data class Managed(val version: String, val type: String?, val exclusions: Set<String>)
    private data class Model(
        val properties: Map<String, String>,
        val management: Map<String, Managed>,
        val dependencies: List<Dependency>,
        val packaging: String
    )

    fun resolve(roots: List<Dependency>, offline: Boolean = false): List<Artifact> {
        val models = mutableMapOf<MavenArtifactCache.Coordinate, Model>()
        val active = mutableSetOf<MavenArtifactCache.Coordinate>()
        val queue = java.util.ArrayDeque<Dependency>()
        val constraints = linkedMapOf<String, Managed>()
        val enforced = linkedMapOf<String, Managed>()
        roots.filter { it.type in setOf("platform", "enforcedPlatform") }.forEach { root ->
            val bom = model(root.coordinate, offline, models, active)
            require(bom.packaging == "pom") { "Platform must be a Maven POM: ${root.coordinate}" }
            bom.management.forEach { (key, value) ->
                constraints.putIfAbsent(key, value)
                if (root.type == "enforcedPlatform") enforced[key] = value
            }
        }
        fun applyPlatform(dependency: Dependency): Dependency {
            val coordinate = dependency.coordinate
            val key = "${coordinate.group}:${coordinate.artifact}"
            val managed = enforced[key] ?: if (coordinate.version == "PREVIEW_MANAGED_VERSION") {
                constraints[key] ?: throw IOException("No BOM version for $key")
            } else null
            return if (managed == null) dependency else dependency.copy(
                coordinate = coordinate.copy(version = managed.version),
                type = dependency.type ?: managed.type,
                exclusions = dependency.exclusions + managed.exclusions
            )
        }
        queue.addAll(roots.filterNot { it.type in setOf("platform", "enforcedPlatform") }.map(::applyPlatform))
        val selected = mutableMapOf<String, MavenArtifactCache.Coordinate>()
        val visited = mutableSetOf<Pair<MavenArtifactCache.Coordinate, Set<String>>>()
        val artifacts = linkedMapOf<String, Artifact>()
        while (queue.isNotEmpty()) {
            val dependency = queue.removeFirst()
            val c = dependency.coordinate
            val key = "${c.group}:${c.artifact}"
            val winner = selected.getOrPut(key) { c }
            if (winner != c || !visited.add(c to dependency.exclusions)) continue
            check(visited.size <= 10000) { "Dependency graph exceeds limit" }
            val model = model(c, offline, models, active)
            val type = dependency.type ?: model.packaging
            if (type != "pom" && key !in artifacts) {
                val extension = when (type) {
                    "aar" -> "aar"
                    "jar", "bundle" -> "jar"
                    else -> throw IOException("Unsupported Maven artifact type: $type ($key)")
                }
                artifacts[key] = Artifact(c, extension, cache.fetch(c, extension, offline))
            }
            model.dependencies.forEach { child ->
                val cc = child.coordinate
                if (dependency.exclusions.none { exclusion ->
                    val parts = exclusion.split(':')
                    parts.size == 2 && (parts[0] == "*" || parts[0] == cc.group) &&
                        (parts[1] == "*" || parts[1] == cc.artifact)
                }) queue.add(applyPlatform(child.copy(exclusions = dependency.exclusions + child.exclusions)))
            }
        }
        return artifacts.values.toList()
    }

    private fun model(
        c: MavenArtifactCache.Coordinate,
        offline: Boolean,
        memo: MutableMap<MavenArtifactCache.Coordinate, Model>,
        active: MutableSet<MavenArtifactCache.Coordinate>
    ): Model {
        memo[c]?.let { return it }
        check(active.size < 64 && active.add(c)) { "Circular or excessive POM inheritance: $c" }
        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            val root = factory.newDocumentBuilder().parse(cache.fetch(c, "pom", offline)).documentElement
            val raw = root.child("properties")?.elements()?.associate { it.tagName to it.textContent.trim() }.orEmpty()
            val parent = root.child("parent")?.let {
                val p = MavenArtifactCache.Coordinate(
                    expand(it.required("groupId"), raw),
                    expand(it.required("artifactId"), raw),
                    expand(it.required("version"), raw)
                )
                model(p, offline, memo, active)
            }
            val props = parent?.properties.orEmpty().toMutableMap()
            props.putAll(raw)
            props.putAll(mapOf("project.groupId" to c.group, "project.artifactId" to c.artifact,
                "project.version" to c.version, "pom.groupId" to c.group,
                "pom.artifactId" to c.artifact, "pom.version" to c.version))
            val management = parent?.management.orEmpty().toMutableMap()
            val entries = root.child("dependencyManagement")?.child("dependencies")?.elements("dependency").orEmpty()
            val imported = linkedMapOf<String, Managed>()
            for (entry in entries) {
                if (entry.value("scope")?.let { expand(it, props) } != "import") continue
                val key = key(entry, props)
                val version = entry.value("version")?.let { expand(it, props) }
                    ?: management[key]?.version ?: throw IOException("Missing BOM version: $key")
                val parts = key.split(':')
                val bom = model(MavenArtifactCache.Coordinate(parts[0], parts[1], version), offline, memo, active)
                bom.management.forEach { (k, v) -> imported.putIfAbsent(k, v) }
            }
            management.putAll(imported)
            for (entry in entries) {
                if (entry.value("scope")?.let { expand(it, props) } == "import") continue
                val key = key(entry, props)
                val old = management[key]
                val version = entry.value("version")?.let { expand(it, props) }
                    ?: old?.version ?: throw IOException("Missing managed version: $key")
                management[key] = Managed(version, entry.value("type")?.let { expand(it, props) } ?: old?.type,
                    old?.exclusions.orEmpty() + exclusions(entry, props))
            }
            val dependencies = linkedMapOf<String, Dependency>()
            parent?.dependencies.orEmpty().forEach { dependencies["${it.coordinate.group}:${it.coordinate.artifact}"] = it }
            for (entry in root.child("dependencies")?.elements("dependency").orEmpty()) {
                val key = key(entry, props)
                val scope = expand(entry.value("scope") ?: "compile", props)
                if (scope !in setOf("compile", "runtime") || expand(entry.value("optional") ?: "false", props) == "true") {
                    dependencies.remove(key)
                    continue
                }
                if (entry.value("classifier") != null) throw IOException("Classified dependencies are not supported: $key")
                val managed = management[key]
                val version = entry.value("version")?.let { expand(it, props) }
                    ?: managed?.version ?: throw IOException("Missing dependency version: $key")
                val parts = key.split(':')
                dependencies[key] = Dependency(MavenArtifactCache.Coordinate(parts[0], parts[1], version),
                    entry.value("type")?.let { expand(it, props) } ?: managed?.type,
                    managed?.exclusions.orEmpty() + exclusions(entry, props))
            }
            return Model(props, management, dependencies.values.toList(),
                expand(root.value("packaging") ?: "jar", props)).also { memo[c] = it }
        } finally {
            active.remove(c)
        }
    }

    private fun key(e: Element, props: Map<String, String>) =
        expand(e.required("groupId"), props) + ":" + expand(e.required("artifactId"), props)

    private fun exclusions(e: Element, props: Map<String, String>): Set<String> =
        e.child("exclusions")?.elements("exclusion")?.map { key(it, props) }?.toSet().orEmpty()

    private fun expand(value: String, props: Map<String, String>): String {
        val pattern = Regex("\\$\\{([^}]+)}")
        var result = value
        repeat(32) {
            if (!pattern.containsMatchIn(result)) return result
            result = pattern.replace(result) { match ->
                props[match.groupValues[1]] ?: throw IOException("Unresolved Maven property: ${match.value}")
            }
        }
        throw IOException("Circular Maven property: $value")
    }

    private fun Element.elements(name: String? = null): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
            .filter { name == null || it.tagName == name }
    private fun Element.child(name: String): Element? = elements(name).firstOrNull()
    private fun Element.value(name: String): String? = child(name)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
    private fun Element.required(name: String): String = value(name) ?: throw IOException("Missing POM element: $name")
}
