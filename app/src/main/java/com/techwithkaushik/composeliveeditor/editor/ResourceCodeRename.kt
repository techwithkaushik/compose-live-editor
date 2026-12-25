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
}
