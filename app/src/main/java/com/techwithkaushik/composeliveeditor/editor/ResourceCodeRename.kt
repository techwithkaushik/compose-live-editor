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
        require(!imports.any { it.groupValues[1].contains(".R.") || it.groupValues[2].isNotEmpty() && it.groupValues[1].endsWith(".R") }) {
            "Static or aliased resource imports require manual review"
        }
        require(!Regex("""\b(?:class|object|interface|val|var)\s+R\b""").containsMatchIn(code)) { "Shadowed R symbol requires manual review" }
        val pattern = Regex("""(?<![\w.])((?:[A-Za-z_]\w*\s*\.\s*)*R)\s*\.\s*"""+Regex.escape(type)+"""\s*\.\s*("""+Regex.escape(oldField)+""")(?!\w)""")
        val edits = mutableListOf<IntRange>()
        for (match in pattern.findAll(code)) {
            val owner = match.groupValues[1].replace(Regex("""\s+"""), "")
            if (owner == "$namespace.R" || owner == "R" && !foreignR && (localR || pkg == namespace)) {
                require(!spans.any { it.first <= match.range.last && it.last >= match.range.first }) { "Interleaved comments require manual review" }
                edits.add(match.groups[2]!!.range)
            } else if (owner == "R") error("Unresolved R owner requires manual review")
        }
        var result = source
        for (range in edits.asReversed()) result = result.replaceRange(range, newField)
        return result
    }
}
