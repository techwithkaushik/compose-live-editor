package com.techwithkaushik.composeliveeditor.editor

object XmlQuickFixes {
    data class Fix(val start: Int, val end: Int, val original: String, val replacement: String)
    fun suggest(source: String, diagnostic: EditorDiagnostic, catalog: Array<String>): List<Fix> {
        val lines = source.split('\n')
        val line = lines.getOrNull(diagnostic.line - 1) ?: return emptyList()
        val offset = lines.take(diagnostic.line - 1).sumOf { it.length + 1 }
        val original: String
        val candidates: List<String>
        when {
            diagnostic.ruleId.startsWith("xml-resource:") -> {
                original = diagnostic.message.substringAfter("Resource not found in current index: ", "")
                if (original.isEmpty()) return emptyList()
                candidates = catalog.filter { it.startsWith(original.substringBefore('/') + "/") }
            }
            diagnostic.ruleId.startsWith("xml-attribute:") -> {
                val attr = diagnostic.ruleId.substringAfter(':')
                original = diagnostic.message.substringAfter("Unexpected value for android:$attr: ", "")
                candidates = when (attr) {
                    "orientation" -> listOf("horizontal", "vertical")
                    "visibility" -> listOf("visible", "invisible", "gone")
                    "layout_width", "layout_height" -> listOf("match_parent", "wrap_content", "0dp")
                    "scaleType" -> listOf("center", "centerCrop", "centerInside", "fitCenter", "fitXY", "matrix")
                    "enabled", "clickable", "focusable", "checked", "selected", "longClickable", "focusableInTouchMode" -> listOf("true", "false")
                    else -> emptyList()
                }
            }
            else -> return emptyList()
        }
        if (original.isEmpty() || original.length > 256) return emptyList()
        val match = Regex("""(["'])"""+Regex.escape(original)+"""(["'])""").findAll(line).filter {
            it.groupValues[1] == it.groupValues[2]
        }.toList().singleOrNull() ?: return emptyList()
        val start = offset + match.range.first + 1
        return candidates.asSequence().distinct().filter { it != original && it.length <= 256 }
            .map { it to distance(original, it) }.filter { it.second <= maxOf(3, original.length / 3) }
            .sortedBy { it.second }.take(3).map { Fix(start, start + original.length, original, it.first) }.toList()
    }
    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1)
            next[0] = i + 1
            for (j in b.indices) next[j+1] = minOf(next[j]+1, row[j+1]+1, row[j]+if(a[i]==b[j]) 0 else 1)
            row = next
        }
        return row.last()
    }
}
