package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import com.techwithkaushik.composeliveeditor.editor.XmlResourceTokens.resourceReference
import com.techwithkaushik.composeliveeditor.editor.XmlResourceTokens.protectedXml
import com.techwithkaushik.composeliveeditor.editor.XmlResourceTokens.isReference
import com.techwithkaushik.composeliveeditor.editor.XmlResourceTokens.shorthandTheme

object XmlResourceRename {
    data class Change(val file: File, val before: String, val after: String)
    data class Move(val from: File, val to: File)
    data class Plan(val oldName: String, val newName: String, val changes: List<Change>, val moves: List<Move> = emptyList())
    private val qualifiedTypes = setOf("id","attr","style","string","color","dimen","bool","integer","plurals","array","layout","drawable","mipmap","font","menu","anim","animator","xml","raw","navigation")
    fun plan(workspace: File, source: String, cursor: Int, active: File?, newName: String): Plan {
        require(Regex("[a-zA-Z_][a-zA-Z0-9_.]*").matches(newName)) { "Invalid resource identifier" }
        val selectionProtected = protectedXml(source)
        val regular = resourceReference.findAll(source)
            .firstOrNull { cursor in it.range.first..(it.range.last+1) && isReference(source,it,selectionProtected) }
        val selected = regular ?: shorthandTheme.findAll(source)
            .firstOrNull { cursor in it.range.first..(it.range.last+1) && isReference(source,it,selectionProtected) }
            ?: error("Select a supported resource reference")
        val selectedNamespace = selected.groupValues[2].removePrefix("*")
        val type = if (regular == null) "attr" else selected.groupValues[3]
        val old = if (regular == null) selected.groupValues[3] else selected.groupValues[4]
        val selectedIdDeclaration = type == "id" && selected.groupValues[1] == "@+"
        require(!selectedIdDeclaration || selectedNamespace.isEmpty()) { "ID declarations cannot be namespace-qualified" }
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
        var ownerDeclarations = emptySet<File>()
        var xmlResolver: ResourceVisibility.Resolver? = null
        val affected = graph?.let {
            require(type in qualifiedTypes) {
                "This resource type requires additional cross-module semantic resolution"
            }
            val index = ResourceOwnershipIndex.build(it)
            val consumer = it.owner(requireNotNull(active)) ?: error("Active module is not indexed")
            val resolver = ResourceVisibility.Resolver(it,index,ResourceVisibility.Mode.NON_TRANSITIVE)
            val resolution = when {
                selectedIdDeclaration -> resolver.localDeclaration(consumer.path,type,old)
                selectedNamespace.isEmpty() -> resolver.xml(consumer.path,type,old)
                else -> resolver.xmlQualified(consumer.path,selectedNamespace,type,old)
            }
            val owner = (resolution as? ResourceVisibility.Resolution.Owned)?.module
                ?: error("Resource ownership is unknown or ambiguous")
            if (type == "style") {
                val visible = resolver.affectedConsumers(owner).flatMap { path -> resolver.reachable(path) }.toSet()
                val normalized = setOf(old.replace('.', '_'),newName.replace('.', '_'))
                require(index.declarations.none { (key,declarations) ->
                    key.type == "style" && key.name != old && key.name.replace('.', '_') in normalized &&
                        declarations.any { it.module in visible }
                }) { "Generated R.style field collision" }
            }
            require(resolver.collisionCandidates(owner,type,newName).isEmpty()) { "Resource rename would introduce a collision" }
            resourceOwner = owner
            ownerDeclarations = index.declarations[ResourceOwnershipIndex.Key(type,old)].orEmpty()
                .filter { it.module == owner }.map { it.file.canonicalFile }.toSet()
            require(ownerDeclarations.isNotEmpty()) { "Selected resource has no indexed declarations" }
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
        fun ownsDeclaration(file: File): Boolean = graph == null ||
            (graph.owner(file)?.path == resourceOwner && file.canonicalFile in ownerDeclarations)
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
            for (file in candidates.filter { graph == null || graph.owner(it)?.path == resourceOwner }) {
                require(file.canonicalFile.toPath().startsWith(root)) { "Unsafe resource path" }
                val base = file.name.substringBefore('.')
                require(base != newName) { "Target resource filename exists: " + file.name }
                if (base == old) {
                    require(ownsDeclaration(file)) { "Unindexed resource file requires manual review: "+file.name }
                    moves.add(Move(file, File(file.parentFile, newName + file.name.removePrefix(old))))
                }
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
        fun targetsModules(resolution: ResourceVisibility.Resolution, modules: Set<String>, context: String): Boolean =
            when (resolution) {
                is ResourceVisibility.Resolution.Owned -> resolution.module in modules
                is ResourceVisibility.Resolution.Ambiguous -> {
                    require(resolution.modules.intersect(modules).isEmpty()) { "Ambiguous resource reference requires manual review: "+context }
                    false
                }
                ResourceVisibility.Resolution.Unknown -> error("Resource ownership or visibility is unresolved: "+context)
            }
        fun targetsSelected(resolution: ResourceVisibility.Resolution, context: String): Boolean =
            targetsModules(resolution,setOf(requireNotNull(resourceOwner)),context)
        fun idDeclarationTarget(file: File, namespace: String): Boolean {
            require(namespace.isEmpty()) { "ID declarations cannot be namespace-qualified: "+file.name }
            if (graph == null) return true
            val consumer = graph.owner(file) ?: error("Source module not indexed: "+file.name)
            val target = targetsSelected(requireNotNull(xmlResolver).localDeclaration(consumer.path,"id",old),
                "ID declaration in "+file.name)
            if (target) require(ownsDeclaration(file)) { "Unindexed ID declaration requires manual review: "+file.name }
            return target
        }
        fun xmlTarget(file: File, namespace: String): Boolean {
            if (namespace == "android") return false
            if (namespace.isNotEmpty()) require(type in qualifiedTypes) {
                "Qualified resource type requires manual review: "+file.name
            }
            if (graph == null) {
                require(namespace.isEmpty() || namespace == targetNamespace) {
                    "Unknown resource namespace requires manual review: "+namespace+" in "+file.name
                }
                return true
            }
            val consumer = graph.owner(file) ?: error("Source module not indexed: "+file.name)
            val resolver = requireNotNull(xmlResolver)
            val resolution = if (namespace.isEmpty()) resolver.xml(consumer.path,type,old)
                else resolver.xmlQualified(consumer.path,namespace,type,old)
            return targetsSelected(resolution, (namespace.ifEmpty { consumer.path })+" in "+file.name)
        }
        fun isValues(file: File): Boolean = file.extension == "xml" &&
            file.parentFile?.name?.substringBefore('-') == "values" && file.parentFile?.parentFile?.name == "res"
        fun ownerModule(file: File): Boolean = graph == null || graph.owner(file)?.path == resourceOwner
        fun memberTarget(file: File, symbol: ValueResourceSymbols.Symbol): Boolean {
            val namespace = symbol.name.substringBefore(':',"")
            if (symbol.explicitAttribute && namespace.isEmpty() && graph != null) {
                val consumer = graph.owner(file) ?: error("Source module not indexed: "+file.name)
                return targetsSelected(requireNotNull(xmlResolver).localDeclaration(consumer.path,"attr",old),file.name)
            }
            return xmlTarget(file,namespace)
        }
        val generatedRenames = linkedMapOf<String,String>()
        val generatedOwners = linkedMapOf<String,MutableSet<String>>()
        val knownGenerated = mutableSetOf<String>()
        val generatedOrigins = mutableMapOf<Pair<String,String>,MutableSet<Pair<String?,String>>>()
        val generatedArrays = mutableSetOf<Pair<String,String>>()
        val selectedGenerated = mutableSetOf<Pair<String,String>>()
        if (type == "attr") for (file in files.filter(::isValues)) {
            require(file.length() <= 2*1024*1024) { "Values XML exceeds rename limit: "+file.name }
            val text = if (file == active) source else file.readText()
            val symbols = ValueResourceSymbols.scan(text)
            val moduleKey = if (graph == null) ":" else
                (graph.owner(file)?.path ?: error("Source module not indexed: "+file.name))
            for (symbol in symbols) {
                if (symbol.type == "styleable" && symbol.kind == ValueResourceSymbols.Kind.DECLARATION)
                    generatedArrays.add(moduleKey to symbol.name.replace('.', '_'))
                val field = ValueResourceSymbols.generatedField(symbol) ?: continue
                knownGenerated.add(field)
                generatedOrigins.getOrPut(moduleKey to field) { linkedSetOf() }.add(symbol.styleable to symbol.name)
                if (symbol.name.substringAfter(':') != old || !memberTarget(file,symbol)) continue
                require(':' !in symbol.name) { "Package-qualified styleable member generation requires manual review: "+file.name }
                val replacement = requireNotNull(ValueResourceSymbols.generatedField(symbol.copy(name = newName)))
                require(generatedRenames[field] == null || generatedRenames[field] == replacement) {
                    "Generated styleable field is ambiguous: "+field
                }
                require(symbols.none { other -> other != symbol &&
                    (ValueResourceSymbols.generatedField(other) == replacement ||
                        other.type == "styleable" && other.name.replace('.', '_') == replacement) }) {
                    "Generated styleable destination collision: "+replacement
                }
                generatedRenames[field] = replacement
                selectedGenerated.add(moduleKey to field)
                if (graph != null) {
                    val module = graph.owner(file) ?: error("Source module not indexed: "+file.name)
                    require(requireNotNull(xmlResolver).collisionCandidates(module.path,"styleable",replacement).isEmpty()) {
                        "Generated styleable destination collision: "+replacement
                    }
                    generatedOwners.getOrPut(field) { linkedSetOf() }.add(module.path)
                }
            }
        }
        for ((module,field) in selectedGenerated) {
            val destination = module to generatedRenames.getValue(field)
            require(generatedOrigins[module to field]?.size == 1 && (module to field) !in generatedArrays) {
                "Ambiguous generated styleable field: "+field
            }
            require(destination !in generatedOrigins && destination !in generatedArrays) {
                "Generated styleable destination collision: "+destination.second
            }
        }
        fun codeTarget(file: File, namespace: String, kind: String, name: String, modules: Set<String>): Boolean {
            if (namespace == "android") return false
            if (graph == null) {
                require(namespace == targetNamespace) { "Unknown R namespace: "+namespace }
                return true
            }
            val consumer = graph.owner(file) ?: error("Source module not indexed: "+file.name)
            require(graph.modules.values.count { it.namespace == namespace } == 1) {
                "Unknown or ambiguous R namespace: "+namespace+" in "+file.name
            }
            val resolutions = codeResolvers.map { it.code(consumer.path,namespace,kind,name) }
            val targets = resolutions.map { targetsModules(it,modules,namespace+" in "+file.name) }.toSet()
            require(targets.size == 1) { "R visibility differs by R class mode: "+namespace+" in "+file.name }
            return targets.single()
        }
        for (file in files) {
            require(file.canonicalFile.toPath().startsWith(root) && file.length() <= 2*1024*1024) { "Unsafe or oversized source file" }
            val before = if (file == active) source else file.readText()
            if (file.extension != "xml") {
                var rewritten = if (graph != null) {
                    ResourceCodeRename.rewriteScoped(before,type,old,newName) { namespace ->
                        codeTarget(file,namespace,type,old,setOf(requireNotNull(resourceOwner)))
                    }
                } else if (codeOld.containsMatchIn(before) || before.contains(old.replace('.', '_'))) {
                    require(namespaces.size == 1) { "Resource namespace is ambiguous; code references require manual review" }
                    ResourceCodeRename.rewrite(before,type,old,newName,namespaces.single())
                } else before
                if (type == "attr") {
                    val fields = Regex("""\bstyleable\s*\.\s*(\w+_"""+Regex.escape(old)+""")\b""")
                        .findAll(before).map { it.groupValues[1] }.toSet()
                    require(fields.all { it in knownGenerated }) { "Unknown generated styleable field requires manual review: "+file.name }
                    for ((field,replacement) in generatedRenames) {
                        rewritten = ResourceCodeRename.rewriteScoped(rewritten,"styleable",field,replacement) { namespace ->
                            codeTarget(file,namespace,"styleable",field,generatedOwners[field].orEmpty())
                        }
                    }
                }
                if (rewritten != before) changes.add(Change(file,before,rewritten))
                continue
            }
            val protected = protectedXml(before)
            val references = resourceReference.findAll(before).filter {
                it.groupValues[3] == type && isReference(before,it,protected)
            }.toList()
            if (inScope(file)) require(references.none {
                it.groupValues[4] == newName &&
                    (it.groupValues[2].isEmpty() || it.groupValues[2].removePrefix("*") == targetNamespace)
            }) { "Target resource already exists or is referenced: "+file.name }
            var after = resourceReference.replace(before) { match ->
                val namespace = match.groupValues[2].removePrefix("*")
                if (match.groupValues[3] != type || match.groupValues[4] != old ||
                    !isReference(before,match,protected)) match.value
                else {
                    val idDeclaration = type == "id" && match.groupValues[1] == "@+"
                    val target = if (idDeclaration) idDeclarationTarget(file,namespace) else xmlTarget(file,namespace)
                    if (!target) match.value
                    else {
                        if (idDeclaration) declaration = true
                        match.value.removeSuffix(old)+newName
                    }
                }
            }
            if (type == "attr") {
                val spans = protectedXml(after)
                val snapshot = after
                after = shorthandTheme.replace(snapshot) { match ->
                    if (match.groupValues[3] == old && isReference(snapshot,match,spans) && xmlTarget(file,match.groupValues[2]))
                        match.value.removeSuffix(old)+newName else match.value
                }
                after = XmlAttributeRename.rewriteScoped(after,old,newName) { namespace -> xmlTarget(file,namespace) }
            }
            if (isValues(file)) {
                val symbols = ValueResourceSymbols.scan(after)
                val own = ownerModule(file)
                if (type == "style") {
                    if (own) require(old.substringBeforeLast('.', "") == newName.substringBeforeLast('.', "")) {
                        "Changing implicit style parent requires manual review"
                    }
                    for (symbol in symbols.filter { it.type == "style" && it.implicitParent == old }) {
                        require(!xmlTarget(file,"")) { "Implicit child style inheritance requires manual review: "+file.name }
                    }
                    if (own) require(symbols.none { it.type == "style" &&
                        it.kind == ValueResourceSymbols.Kind.DECLARATION && it.name != old &&
                        it.name.replace('.', '_') in setOf(old.replace('.', '_'),newName.replace('.', '_')) }) {
                        "Generated R.style field collision: "+file.name
                    }
                }
                val matching = symbols.filter { it.type == type }
                if (own) require(matching.none { it.name == newName &&
                    it.kind in setOf(ValueResourceSymbols.Kind.DECLARATION,ValueResourceSymbols.Kind.METADATA) }) {
                    "Target resource or symbol already exists: "+file.name
                }
                for (symbol in matching.sortedByDescending { it.nameRange.first }) {
                    val namespace = symbol.name.substringBefore(':',"")
                    val localName = if (symbol.kind == ValueResourceSymbols.Kind.STYLE_PARENT)
                        symbol.name.substringAfter(':').substringAfter("style/") else symbol.name.substringAfter(':')
                    if (localName != old) continue
                    val target = when (symbol.kind) {
                        ValueResourceSymbols.Kind.DECLARATION, ValueResourceSymbols.Kind.METADATA -> own && namespace.isEmpty()
                        ValueResourceSymbols.Kind.ATTRIBUTE_REFERENCE, ValueResourceSymbols.Kind.STYLE_PARENT ->
                            xmlTarget(file,namespace)
                        ValueResourceSymbols.Kind.STYLEABLE_MEMBER -> memberTarget(file,symbol)
                    }
                    if (!target) continue
                    if (symbol.kind in setOf(ValueResourceSymbols.Kind.ATTRIBUTE_REFERENCE,ValueResourceSymbols.Kind.STYLEABLE_MEMBER)) {
                        require(matching.none { other ->
                            other.kind == symbol.kind && other.styleable == symbol.styleable &&
                                other.name.substringAfter(':') == newName &&
                                other.name.substringBefore(':',"") != "android"
                        }) { "Attribute destination collision: "+file.name }
                    }
                    if (symbol.kind == ValueResourceSymbols.Kind.DECLARATION ||
                        symbol.kind == ValueResourceSymbols.Kind.STYLEABLE_MEMBER && (symbol.explicitAttribute || graph == null || ownsDeclaration(file))) {
                        require(ownsDeclaration(file)) { "Unindexed resource declaration requires manual review: "+file.name }
                        declaration = true
                    }
                    after = after.replaceRange(symbol.nameRange,symbol.name.removeSuffix(old)+newName)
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
