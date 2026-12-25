package com.techwithkaushik.composeliveeditor.editor

object XmlResourceDiagnostics {
    private val reference = Regex("""^@(?!\+)(string|drawable|mipmap|color|dimen|layout|style|id|array|integer|bool|anim|animator|font|menu|xml|raw|plurals|fraction|navigation|interpolator|transition)/([A-Za-z_][A-Za-z0-9_.]*)$""")
    private val token = Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>|"[^"]*"|'[^']*'""")
    private val declaredId = Regex("""^@\+id/([A-Za-z_][A-Za-z0-9_]*)$""")

    fun analyze(source: String, catalog: Array<String>): List<EditorDiagnostic> {
        if (catalog.isEmpty()) return emptyList()
        val known = catalog.filter { it.startsWith("@") }.toHashSet()
        val tokens = token.findAll(source).filter { it.value.startsWith('"') || it.value.startsWith('\'') }.toList()
        tokens.forEach { match ->
            declaredId.matchEntire(match.value.drop(1).dropLast(1))?.let {
                known.add("@id/"+it.groupValues[1])
            }
        }
        if (known.isEmpty()) return emptyList()
        val lineStarts = mutableListOf(0)
        source.forEachIndexed { index, char -> if (char == '\n') lineStarts.add(index + 1) }
        return tokens.mapNotNull { match ->
            val value = match.value.drop(1).dropLast(1)
            val ref = reference.matchEntire(value) ?: return@mapNotNull null
            if (value in known || value.replace('.', '_') in known) return@mapNotNull null
            val offset = match.range.first + 1
            val found = lineStarts.binarySearch(offset)
            val line = if (found >= 0) found else -found - 2
            EditorDiagnostic("Resource not found in current index: $value", line + 1,
                offset - lineStarts[line] + 1, DiagnosticSeverity.WARNING, "xml-resource:"+ref.groupValues[1])
        }.take(200)
    }
}
