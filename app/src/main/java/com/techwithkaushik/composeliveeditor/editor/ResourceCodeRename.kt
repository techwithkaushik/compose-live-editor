package com.techwithkaushik.composeliveeditor.editor

object ResourceCodeRename {
    fun rewrite(source: String, type: String, old: String, replacement: String, namespace: String): String {
        require(namespace.matches(Regex("""[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*""")))
        val oldField = old.replace('.', '_')
        val newField = replacement.replace('.', '_')
        // Reject constructs that need a full language lexer or symbol resolver.
        require(!source.contains("\"\"\"") && !source.contains("\\u")) { "Raw strings or Unicode escapes require manual review" }
        val protected = Regex("""//[^\r\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'""")
        val spans = protected.findAll(source).map { it.range }.toList()
        val masked = StringBuilder(source)
        for (span in spans) for (i in span) if (masked[i] != '\n' && masked[i] != '\r') masked.setCharAt(i, ' ')
        val code = masked.toString()
        val imports = Regex("""(?m)^\s*import\s+(?:static\s+)?([A-Za-z_][\w.]*(?:\.\*)?)(?:\s+as\s+(\w+))?""").findAll(code).toList()
        val localR = imports.any { it.groupValues[1] == "$namespace.R" && it.groupValues[2].isEmpty() }
        val foreignR = imports.any { it.groupValues[1].endsWith(".R") && it.groupValues[1] != "$namespace.R" }
        val pkg = Regex("""(?m)^\s*package\s+([\w.]+)""").find(code)?.groupValues?.get(1)
        val aliases = imports.filter { it.groupValues[1] == "$namespace.R" && it.groupValues[2].isNotEmpty() }.map { it.groupValues[2] }.toSet()
        val fieldPath = "$namespace.R.$type.$oldField"
        val fieldImports = imports.filter { it.groupValues[1] == fieldPath }
        require(!imports.any { it.groupValues[1].contains(".R.") && it.groupValues[1] != fieldPath && it.groupValues[1].endsWith(".*") }) {
            "Wildcard resource imports require manual review"
        }
        val unaliased = fieldImports.any { it.groupValues[2].isEmpty() }
        // Import-only edits are safe when no unqualified usages need resolution.
        if (unaliased) {
            val occurrences = Regex("""(?<![\w.])"""+Regex.escape(oldField)+"""(?!\w)""").findAll(code)
            require(occurrences.none()) { "Unqualified resource usages require semantic resolution" }
            require(!imports.any { it.groupValues[1] != fieldPath &&
                (it.groupValues[1].substringAfterLast('.') == newField || it.groupValues[2] == newField) }) {
                "Resource import name collision"
            }
        }
        require(!Regex("""\b(?:class|object|interface|val|var)\s+R\b""").containsMatchIn(code)) { "Shadowed R symbol requires manual review" }
        val owners = (listOf("R") + aliases).joinToString("|") { Regex.escape(it) }
        val pattern = Regex("""(?<![\w.])((?:[A-Za-z_]\w*\s*\.\s*)*(?:"""+owners+"""))\s*\.\s*"""+Regex.escape(type)+"""\s*\.\s*("""+Regex.escape(oldField)+""")(?!\w)""")
        for (alias in aliases) require(!Regex("""\b(?:class|object|interface|val|var)\s+"""+Regex.escape(alias)+"""\b""").containsMatchIn(code)) { "Shadowed resource alias requires manual review" }
        val edits = mutableListOf<IntRange>()
        for (fieldImport in fieldImports) {
            val path = fieldImport.groups[1]!!.range
            edits.add((path.last-oldField.length+1)..path.last)
        }
        for (match in pattern.findAll(code)) {
            val owner = match.groupValues[1].replace(Regex("""\s+"""), "")
            if (owner in aliases || owner == "$namespace.R" || owner == "R" && !foreignR && (localR || pkg == namespace)) {
                require(!spans.any { it.first <= match.range.last && it.last >= match.range.first }) { "Interleaved comments require manual review" }
                edits.add(match.groups[2]!!.range)
            } else if (owner == "R") error("Unresolved R owner requires manual review")
        }
        var result = source
        for (range in edits.distinct().sortedByDescending { it.first }) result = result.replaceRange(range, newField)
        return result
    }

    /**
     * Rewrite references only when the caller resolves their generated R namespace
     * to the selected resource. Unknown namespaces must be rejected by the resolver.
     */
    fun rewriteScoped(
        source: String,
        type: String,
        old: String,
        replacement: String,
        resolvesToTarget: (String) -> Boolean
    ): String {
        val oldField = old.replace('.', '_')
        val newField = replacement.replace('.', '_')
        val fieldToken = Regex("""\b"""+Regex.escape(oldField)+"""\b""")
        if (!fieldToken.containsMatchIn(source) && !source.contains("\\u")) return source
        require(!source.contains("\"\"\"") && !source.contains("\\u") && !source.contains('\u0060')) {
            "Raw strings, Unicode escapes or escaped identifiers require manual review"
        }
        val protected = Regex("""//[^\r\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'""")
        val matches = protected.findAll(source).toList()
        require(matches.none { it.value.startsWith("/*") && it.value.drop(2).contains("/*") }) {
            "Nested comments require manual review"
        }
        require(matches.none { it.value.startsWith("\"") && it.value.contains('$') && fieldToken.containsMatchIn(it.value) }) {
            "Resource references in string templates require manual review"
        }
        val masked = StringBuilder(source)
        for (match in matches) for (i in match.range) {
            if (masked[i] != '\n' && masked[i] != '\r') masked.setCharAt(i, ' ')
        }
        val code = masked.toString()
        if (!fieldToken.containsMatchIn(code)) return source
        val imports = Regex("""(?m)^[ \t]*import[ \t]+(?:static[ \t]+)?([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*(?:\.\*)?)(?:[ \t]+as[ \t]+(\w+))?[ \t]*;?[ \t]*\r?$""")
            .findAll(code).toList()
        val pkg = Regex("""(?m)^\s*package\s+([\w.]+)""").find(code)?.groupValues?.get(1)
        require(Regex("""\bimport\b""").findAll(code).all { keyword -> imports.any { keyword.range.first in it.range } }) {
            "Unsupported import syntax requires manual review"
        }
        val bindings = mutableMapOf<String, String>()
        val edits = mutableListOf<IntRange>()
        for (entry in imports) {
            val path = entry.groupValues[1]
            val alias = entry.groupValues[2]
            require(alias != "R" || path.endsWith(".R")) { "Shadowed R import requires manual review" }
            if (path.endsWith(".R")) {
                val name = alias.ifEmpty { "R" }
                val namespace = path.removeSuffix(".R")
                require(bindings[name] == null || bindings[name] == namespace) { "Ambiguous R import: "+name }
                bindings[name] = namespace
            }
            val prefix = ".R."+type
            if (path.endsWith(prefix) || path.endsWith(".R.*") || path.endsWith(prefix+".*")) {
                require(path.startsWith("android.R.")) { "Resource type or wildcard imports require manual review" }
            }
            val suffix = prefix+"."+oldField
            if (!path.endsWith(suffix)) continue
            val namespace = path.removeSuffix(suffix)
            if (!resolvesToTarget(namespace)) continue
            if (alias.isEmpty()) {
                val outsideImports = Regex("""(?<![\w.])"""+Regex.escape(oldField)+"""(?!\w)""").findAll(code)
                require(outsideImports.none { match -> imports.none { match.range.first in it.range } }) {
                    "Unqualified resource usages require semantic resolution"
                }
                require(imports.none { it != entry && (it.groupValues[2] == newField ||
                    it.groupValues[2].isEmpty() && it.groupValues[1].substringAfterLast('.') == newField) }) {
                    "Resource import name collision"
                }
            }
            val range = entry.groups[1]!!.range
            edits.add((range.last-oldField.length+1)..range.last)
        }
        require(imports.none { entry -> entry.groupValues[2] in bindings && !entry.groupValues[1].endsWith(".R") }) {
            "Conflicting resource aliases require manual review"
        }
        val names = (setOf("R") + bindings.keys).joinToString("|") { Regex.escape(it) }
        val pattern = Regex("""(?<![\w.])((?:[A-Za-z_]\w*\s*\.\s*)*(?:"""+names+"""))\s*\.\s*"""+
            Regex.escape(type)+"""\s*\.\s*("""+Regex.escape(oldField)+""")(?!\w)""")
        for (match in pattern.findAll(code)) {
            val owner = match.groupValues[1].replace(Regex("""\s+"""), "")
            val namespace = when {
                owner in bindings -> bindings.getValue(owner)
                owner == "R" -> pkg ?: error("Unresolved R owner requires manual review")
                owner.endsWith(".R") -> owner.removeSuffix(".R")
                else -> error("Unresolved resource alias requires manual review")
            }
            if (!resolvesToTarget(namespace)) continue
            if (!owner.contains('.')) {
                val name = Regex.escape(owner)
                require(!Regex("""\b(?:class|object|interface|val|var|fun|typealias)\s+"""+name+"""\b|\b"""+name+"""\s*:|\b\w+\s+"""+name+"""\s*[,)=;]""").containsMatchIn(code)) {
                    "Shadowed resource symbol requires manual review: "+owner
                }
            }
            require(matches.none { it.range.first <= match.range.last && it.range.last >= match.range.first }) {
                "Interleaved comments require manual review"
            }
            edits.add(match.groups[2]!!.range)
        }
        var result = source
        for (range in edits.distinct().sortedByDescending { it.first }) result = result.replaceRange(range,newField)
        return result
    }
}
