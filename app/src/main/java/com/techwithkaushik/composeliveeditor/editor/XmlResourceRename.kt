package com.techwithkaushik.composeliveeditor.editor

import java.io.File

object XmlResourceRename {
    data class Change(val file: File, val before: String, val after: String)
    data class Move(val from: File, val to: File)
    data class Plan(val oldName: String, val newName: String, val changes: List<Change>, val moves: List<Move> = emptyList())
    private val qualifiedTypes = setOf("string","color","dimen","bool","integer","plurals","array","layout","drawable","mipmap","font","menu","anim","animator","xml","raw","navigation")
    private val resourceReference = Regex("""(@\+?|\?)(?:([*]?[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*):)?(id|attr|string|color|dimen|bool|integer|plurals|array|style|layout|drawable|mipmap|font|menu|anim|animator|xml|raw|navigation)/([A-Za-z_][A-Za-z0-9_.]*)(?![\w.])""")
    private fun protectedXml(source: String) = Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>|<\?[\s\S]*?\?>""").findAll(source).map { it.range }.toList()
    private fun isReference(source: String, match: MatchResult, protected: List<IntRange>): Boolean {
        if (protected.any { match.range.first in it }) return false
        // Android XML resource text can escape @ or ? with a backslash.
        var index = match.range.first-1
        while (index >= 0 && source[index] == '\\') index--
        return (match.range.first-index-1)%2 == 0
    }
    fun plan(workspace: File, source: String, cursor: Int, active: File?, newName: String): Plan {
        require(Regex("[a-zA-Z_][a-zA-Z0-9_.]*").matches(newName)) { "Invalid resource identifier" }
        val selectionProtected = protectedXml(source)
        val selected = resourceReference.findAll(source)
            .firstOrNull { cursor in it.range.first..(it.range.last+1) && isReference(source,it,selectionProtected) }
            ?: error("Select a supported resource reference")
        val selectedNamespace = selected.groupValues[2].removePrefix("*")
        val type = selected.groupValues[3]
        val old = selected.groupValues[4]
        require(selectedNamespace != "android") { "Android framework resources cannot be renamed" }
        require(selectedNamespace.isEmpty() || type in qualifiedTypes) {
            "This qualified resource type requires additional semantic resolution"
        }
        require(if (type == "style") newName.split('.').all { Regex("[A-Za-z_][A-Za-z0-9_]*").matches(it) } else !newName.contains('.')) { "Invalid resource name" }
        require(old != newName) { "Name is unchanged" }
        val workspaceRoot = workspace.canonicalFile.toPath()
        // A module-local rename must not silently leave consumers in another module stale.
        val moduleRoots = workspace.walkTopDown().maxDepth(12)
            .onEnter { it.name !in setOf(".git", ".gradle", "build") && it.canonicalFile.toPath().startsWith(workspaceRoot) }
            .filter { it.isFile && it.name == "AndroidManifest.xml" && it.parentFile.resolve("res").isDirectory }
            .map { it.parentFile.canonicalFile }.distinct().take(2).toList()
        val hasSettings = listOf("settings.gradle.kts","settings.gradle").any { File(workspace,it).isFile }
        val indexed = if (moduleRoots.size > 1 || hasSettings) ResourceModuleIndex.discover(workspace) else null
        val graph = indexed?.takeIf { candidate ->
            moduleRoots.size > 1 || candidate.modules.values.count {
                it.namespace != null || File(it.directory,"src").isDirectory
            } > 1
        }
        var codeResolvers = emptyList<ResourceVisibility.Resolver>()
        var resourceOwner: String? = null
        var xmlResolver: ResourceVisibility.Resolver? = null
        val affected = graph?.let {
            require(type in qualifiedTypes) {
                "This resource type requires additional cross-module semantic resolution"
            }
            val index = ResourceOwnershipIndex.build(it)
            val consumer = it.owner(requireNotNull(active)) ?: error("Active module is not indexed")
            val resolver = ResourceVisibility.Resolver(it,index,ResourceVisibility.Mode.NON_TRANSITIVE)
            val resolution = if (selectedNamespace.isEmpty()) resolver.xml(consumer.path,type,old)
                else resolver.xmlQualified(consumer.path,selectedNamespace,type,old)
            val owner = (resolution as? ResourceVisibility.Resolution.Owned)?.module
                ?: error("Resource ownership is unknown or ambiguous")
            require(index.owners(type,old) == setOf(owner)) { "Resource has multiple module owners" }
            require(resolver.collisionCandidates(owner,type,newName).isEmpty()) { "Resource rename would introduce a collision" }
            resourceOwner = owner
            xmlResolver = resolver
            val properties = java.util.Properties()
            val config = File(workspace, "gradle.properties")
            if (config.isFile) {
                require(config.length() <= 1024*1024) { "Gradle properties file too large" }
                config.inputStream().use { stream -> properties.load(stream) }
            }
            val modes = when (properties.getProperty("android.nonTransitiveRClass")?.trim()) {
                "true" -> listOf(ResourceVisibility.Mode.NON_TRANSITIVE)
                "false" -> listOf(ResourceVisibility.Mode.TRANSITIVE)
                null -> ResourceVisibility.Mode.values().toList()
                else -> error("Unknown android.nonTransitiveRClass value")
            }
            codeResolvers = modes.map { mode -> ResourceVisibility.Resolver(it,index,mode) }
            resolver.affectedConsumers(owner)
        }
        fun inScope(file: File): Boolean = graph == null || graph.owner(file)?.path in affected.orEmpty()
        val root = workspaceRoot
        val changes = mutableListOf<Change>()
        val moves = mutableListOf<Move>()
        val fileTypes = setOf("layout", "drawable", "mipmap", "font", "menu", "anim", "animator", "xml", "raw", "navigation", "color")
        if (type in fileTypes) {
            require(Regex("[a-z_][a-z0-9_]*").matches(newName)) { "Invalid resource filename" }
            val candidates = workspace.walkTopDown().maxDepth(16)
                .onEnter { it.name !in setOf(".git", ".gradle", "build") && it.canonicalFile.toPath().startsWith(root) }
                .filter { it.isFile && it.parentFile?.parentFile?.name == "res" && it.parentFile?.name?.substringBefore('-') == type }.take(12001).toList()
            require(candidates.size <= 12000) { "Resource scan limit exceeded" }
            for (file in candidates.filter(::inScope)) {
                require(file.canonicalFile.toPath().startsWith(root)) { "Unsafe resource path" }
                val base = file.name.substringBefore('.')
                require(base != newName) { "Target resource filename exists: " + file.name }
                if (base == old) moves.add(Move(file, File(file.parentFile, newName + file.name.removePrefix(old))))
            }
        }
        var declaration = moves.isNotEmpty()
        val codeOld = Regex("""\bR\s*\.\s*${type}\s*\.\s*"""+Regex.escape(old.replace('.', '_'))+"""\b""")
        val files = workspace.walkTopDown().maxDepth(16)
            .onEnter { it.name !in setOf(".git", ".gradle", "build") && it.canonicalFile.toPath().startsWith(root) }
            .filter { it.isFile && it.extension in setOf("xml","kt","java") }.take(12001).toList()
        require(files.size <= 12000) { "Workspace exceeds rename scan limit" }
        val namespaces = files.filter { it.name == "AndroidManifest.xml" }.mapNotNull { manifest ->
            val module = manifest.parentFile?.parentFile?.parentFile
            val script = listOfNotNull(module?.resolve("build.gradle.kts"), module?.resolve("build.gradle")).firstOrNull { it.isFile }
            val declared = script?.readText()?.let { Regex("""\bnamespace\s*(?:=\s*)?["']([\w.]+)["']""").find(it)?.groupValues?.get(1) }
            declared ?: Regex("""<manifest\b[^<>]*\bpackage\s*=\s*["']([\w.]+)["']""").find(manifest.readText())?.groupValues?.get(1)
        }.distinct()
        val targetNamespace = if (graph != null) graph.modules.getValue(requireNotNull(resourceOwner)).namespace
            else namespaces.singleOrNull()
        if (selectedNamespace.isNotEmpty()) require(selectedNamespace == targetNamespace) {
            "Selected resource namespace is not the indexed owner"
        }
        fun qualifiedTarget(file: File, namespace: String): Boolean {
            if (namespace == "android") return false
            require(type in qualifiedTypes) { "Qualified resource type requires manual review: "+file.name }
            require(namespace == targetNamespace) { "Unknown or unrelated resource namespace requires manual review: "+namespace+" in "+file.name }
            if (graph != null) {
                val consumer = graph.owner(file) ?: error("Source module not indexed: "+file.name)
                require(xmlResolver?.xmlQualified(consumer.path,namespace,type,old) ==
                    ResourceVisibility.Resolution.Owned(requireNotNull(resourceOwner))) {
                    "Qualified resource owner is not visible or ambiguous: "+namespace+" in "+file.name
                }
            }
            return true
        }
        val styleableOwners = if (type == "attr") files.filter {
            it.extension == "xml" && it.parentFile?.name?.substringBefore('-') == "values" &&
                it.parentFile?.parentFile?.name == "res"
        }.flatMap { file ->
            val xml = (if (file == active) source else file.readText())
                .replace(Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>"""), "")
            Regex("""<declare-styleable\b[^<>]*\bname\s*=\s*["']([\w.]+)["'][^<>]*>([\s\S]*?)</declare-styleable\s*>""")
                .findAll(xml).filter { block ->
                    Regex("""<attr\b[^<>]*\bname\s*=\s*["']"""+Regex.escape(old)+"""["']""").containsMatchIn(block.groupValues[2])
                }.map { it.groupValues[1].replace('.', '_') }.toList()
        }.distinct() else emptyList()
        for (file in files) {
            require(file.canonicalFile.toPath().startsWith(root) && file.length() <= 2*1024*1024) { "Unsafe or oversized source file" }
            val before = if (file == active) source else file.readText()
            if (graph != null) {
                if (file.extension != "xml") {
                    val rewritten = ResourceCodeRename.rewriteScoped(before,type,old,newName) { namespace ->
                        if (namespace == "android") false
                        else {
                            val consumer = graph.owner(file) ?: error("Source module not indexed: "+file.name)
                            require(graph.modules.values.count { it.namespace == namespace } == 1) {
                                "Unknown or ambiguous R namespace: "+namespace+" in "+file.name
                            }
                            val resolutions = codeResolvers.map { it.code(consumer.path,namespace,type,old) }
                            require(resolutions.all { it == ResourceVisibility.Resolution.Owned(requireNotNull(resourceOwner)) }) {
                                "R visibility is unresolved or differs by R class mode: "+namespace+" in "+file.name
                            }
                            true
                        }
                    }
                    if (rewritten != before) changes.add(Change(file,before,rewritten))
                    continue
                }
            }
            if (file.extension != "xml") {
                if (codeOld.containsMatchIn(before) || before.contains(old.replace('.', '_'))) {
                    require(namespaces.size == 1) { "Resource namespace is ambiguous; code references require manual review" }
                    var rewritten = ResourceCodeRename.rewrite(before, type, old, newName, namespaces.single())
                    if (type == "attr") {
                        val known = styleableOwners.map { it+"_"+old }.toSet()
                        val fields = Regex("""\bR\s*\.\s*styleable\s*\.\s*(\w+_"""+Regex.escape(old)+""")\b""")
                            .findAll(before).map { it.groupValues[1] }.toSet()
                        require(fields.all { it in known }) { "Unknown generated styleable field requires manual review: "+file.name }
                        for (owner in styleableOwners) {
                            rewritten = ResourceCodeRename.rewrite(rewritten, "styleable", owner+"_"+old, owner+"_"+newName, namespaces.single())
                        }
                    }
                    if (rewritten != before) changes.add(Change(file, before, rewritten))
                }
                continue
            }
            val protected = protectedXml(before)
            val references = resourceReference.findAll(before).filter {
                it.groupValues[3] == type && isReference(before,it,protected)
            }.toList()
            if (!inScope(file)) {
                for (reference in references.filter { it.groupValues[4] == old }) {
                    val namespace = reference.groupValues[2].removePrefix("*")
                    require(namespace.isNotEmpty() && !qualifiedTarget(file,namespace)) {
                        "Reference outside indexed consumer modules: "+file.name
                    }
                }
                continue
            }
            require(references.none {
                it.groupValues[4] == newName &&
                    (it.groupValues[2].isEmpty() || it.groupValues[2].removePrefix("*") == targetNamespace)
            }) { "Target resource already exists or is referenced: "+file.name }
            if (type == "id") require(!Regex("""<item\b[^>]*\btype\s*=\s*["']id["'][^>]*>""").containsMatchIn(before)) { "Explicit ID declarations require manual review" }
            var after = resourceReference.replace(before) { match ->
                val namespace = match.groupValues[2].removePrefix("*")
                if (match.groupValues[3] != type || match.groupValues[4] != old ||
                    !isReference(before,match,protected) || namespace.isNotEmpty() && !qualifiedTarget(file,namespace)) match.value
                else {
                    if (type == "id" && match.value.startsWith("@+")) declaration = true
                    match.value.removeSuffix(old)+newName
                }
            }
            if (type == "attr") {
                val shorthand = Regex("""\?"""+Regex.escape(old)+"""(?=["'\s<])""")
                require(!shorthand.containsMatchIn(before)) { "Shorthand theme references require manual review: "+file.name }
                after = XmlAttributeRename.rewrite(after, old, newName)
                if (file.parentFile?.name?.substringBefore('-') == "values" && file.parentFile?.parentFile?.name == "res") {
                    val item = Regex("""(<item\b[^<>]*?\bname\s*=\s*["'])"""+Regex.escape(old)+"""(["'])""")
                    val collision = Regex("""<item\b[^<>]*\bname\s*=\s*["']"""+Regex.escape(newName)+"""["']""")
                    require(!item.containsMatchIn(after) || !collision.containsMatchIn(after)) { "Style item collision: "+file.name }
                    after = item.replace(after) { match ->
                        val prefix = after.substring(0, match.range.first)
                        if (prefix.lastIndexOf("<!--") > prefix.lastIndexOf("-->") ||
                            prefix.lastIndexOf("<![CDATA[") > prefix.lastIndexOf("]]>")) match.value
                        else {
                            require(prefix.lastIndexOf("<style ") > prefix.lastIndexOf("</style>")) {
                                "Non-style item requires manual review: "+file.name
                            }
                            match.groupValues[1]+newName+match.groupValues[2]
                        }
                    }
                }
            }
            if (type != "id" && file.parentFile?.name?.substringBefore('-') == "values" && file.parentFile?.parentFile?.name == "res") {
                if (type == "style") {
                    val child = Regex("""<style\b[^<>]*\bname\s*=\s*["']"""+Regex.escape(old)+"""\.[^"']+["']""")
                    require(!child.containsMatchIn(before)) { "Implicit child style inheritance requires manual review: "+file.name }
                    val parent = Regex("""(<style\b[^<>]*?\bparent\s*=\s*["'])"""+Regex.escape(old)+"""(["'])""")
                    after = parent.replace(after) { match ->
                        val prefix = after.substring(0, match.range.first)
                        if (prefix.lastIndexOf("<!--") > prefix.lastIndexOf("-->") ||
                            prefix.lastIndexOf("<![CDATA[") > prefix.lastIndexOf("]]>")) match.value
                        else match.groupValues[1]+newName+match.groupValues[2]
                    }
                    require(old.substringBeforeLast('.', "") == newName.substringBeforeLast('.', "")) {
                        "Changing implicit style parent requires manual review"
                    }
                }
                val declarationTag = if (type == "array") "(?:array|string-array|integer-array)" else type
                val declarationPattern = Regex("""(<"""+declarationTag+"""\b[^<>]*?\bname\s*=\s*["'])"""+Regex.escape(old)+"""(["'])""")
                val collision = Regex("""<"""+declarationTag+"""\b[^<>]*?\bname\s*=\s*["']"""+Regex.escape(newName)+"""["']""")
                require(!collision.containsMatchIn(before)) { "Target resource already declared: "+file.name }
                require(!Regex("""<item\b[^<>]*\btype\s*=\s*["']"""+type+"""["']""").containsMatchIn(before)) { "Generic item declarations require manual review" }
                after = declarationPattern.replace(after) { match ->
                    val prefix = after.substring(0, match.range.first)
                    if (prefix.lastIndexOf("<!--") > prefix.lastIndexOf("-->") ||
                        prefix.lastIndexOf("<![CDATA[") > prefix.lastIndexOf("]]>")) match.value
                    else { declaration = true; match.groupValues[1]+newName+match.groupValues[2] }
                }
            }
            if (after != before) changes.add(Change(file,before,after))
        }
        require(declaration && (changes.isNotEmpty() || moves.isNotEmpty())) { "No local resource declaration found" }
        return Plan(old,newName,changes,moves)
    }
    @Synchronized fun apply(plan: Plan) {
        require(plan.changes.all { it.file.readText() == it.before }) { "Files changed; regenerate rename preview" }
        require(plan.moves.all { it.from.isFile && !it.to.exists() }) { "Resource paths changed; regenerate preview" }
        val moved = mutableListOf<Move>()
        val written = mutableListOf<Change>()
        try {
            for (change in plan.changes) {
                written.add(change)
                change.file.writeText(change.after)
            }
            for (move in plan.moves) {
                java.nio.file.Files.move(move.from.toPath(), move.to.toPath())
                moved.add(move)
            }
        } catch (failure: Exception) {
            for (move in moved.asReversed()) {
                try { java.nio.file.Files.move(move.to.toPath(), move.from.toPath()) } catch (rollback: Exception) { failure.addSuppressed(rollback) }
            }
            for (change in written.asReversed()) {
                try { change.file.writeText(change.before) } catch (rollback: Exception) { failure.addSuppressed(rollback) }
            }
            throw failure
        }
    }
}
