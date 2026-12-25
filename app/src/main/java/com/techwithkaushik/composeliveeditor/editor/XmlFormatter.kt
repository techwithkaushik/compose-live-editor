package com.techwithkaushik.composeliveeditor.editor

object XmlFormatter {
    private val tokens = Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>|<\?[\s\S]*?\?>|<(?:[^<>"']|"[^"]*"|'[^']*')+>|[^<]+""")
    fun format(source: String): String {
        require(XmlDiagnostics.analyze(source).none { it.severity == DiagnosticSeverity.ERROR }) { "Fix XML syntax errors before formatting" }
        val parts = tokens.findAll(source).map { it.value }.toList()
        if (parts.joinToString("") != source) return source
        // Preserve text-bearing documents, CDATA and explicit whitespace semantics.
        if (parts.any { it.startsWith("<![CDATA[") || it.contains("xml:space") ||
            (!it.startsWith("<") && it.isNotBlank()) }) return source
        // Restrict reindentation to layout documents; values XML can contain meaningful whitespace.
        val root = parts.firstOrNull { it.startsWith("<") && !it.startsWith("<?") && !it.startsWith("<!") } ?: return source
        if (root.startsWith("<resources") || root.startsWith("<string") || root.startsWith("<plurals")) return source
        var depth = 0
        val output = mutableListOf<String>()
        for (part in parts) {
            if (part.isBlank()) continue
            if (part.startsWith("</")) depth = (depth-1).coerceAtLeast(0)
            output.add("    ".repeat(depth.coerceAtMost(128)) + part)
            if (part.startsWith("<") && !part.startsWith("</") && !part.startsWith("<!") &&
                !part.startsWith("<?") && !part.endsWith("/>")) depth++
        }
        return output.joinToString("\n") + if (source.endsWith("\n")) "\n" else ""
    }
}
