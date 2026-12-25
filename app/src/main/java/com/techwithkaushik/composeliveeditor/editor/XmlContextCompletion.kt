package com.techwithkaushik.composeliveeditor.editor

object XmlContextCompletion {
    private val values = mapOf(
        "layout_width" to listOf("match_parent", "wrap_content", "0dp"),
        "layout_height" to listOf("match_parent", "wrap_content", "0dp"),
        "orientation" to listOf("horizontal", "vertical"),
        "visibility" to listOf("visible", "invisible", "gone"),
        "gravity" to listOf("center", "start", "end", "top", "bottom", "center_horizontal", "center_vertical"),
        "layout_gravity" to listOf("center", "start", "end", "top", "bottom"),
        "textStyle" to listOf("normal", "bold", "italic"),
        "scaleType" to listOf("center", "centerCrop", "centerInside", "fitCenter", "fitXY", "matrix")
    )
    private val types = mapOf(
        "text" to setOf("string"), "hint" to setOf("string"),
        "textColor" to setOf("color"), "background" to setOf("color", "drawable"),
        "src" to setOf("drawable", "mipmap"), "srcCompat" to setOf("drawable", "mipmap"),
        "id" to setOf("id"), "layout" to setOf("layout"), "theme" to setOf("style"),
        "textSize" to setOf("dimen"), "layout_width" to setOf("dimen"), "layout_height" to setOf("dimen")
    )
    fun filter(source: String, cursor: Int, catalog: Array<String>): Array<String> {
        val end = cursor.coerceIn(0, source.length)
        val prefix = source.substring((end - 8192).coerceAtLeast(0), end)
        val open = prefix.lastIndexOf('<')
        if (open < 0 || prefix.lastIndexOf('>') > open) return catalog
        val tag = prefix.substring(open + 1)
        if (tag.startsWith("!") || tag.startsWith("?")) return emptyArray()
        if (tag.none { it.isWhitespace() }) {
            return catalog.filter { it.substringAfterLast('.').firstOrNull()?.isUpperCase() == true ||
                it in setOf("include", "merge", "fragment") }.toTypedArray()
        }
        val value = Regex("""([\w:.-]+)\s*=\s*(?:"([^"]*)|'([^']*))$""").find(tag)
        if (value != null) {
            val attr = value.groupValues[1].substringAfter(':')
            val expected = types[attr] ?: if (attr.startsWith("padding") || attr.startsWith("layout_margin")) setOf("dimen") else null
            val candidates = catalog.filter { it.startsWith("@") || it.startsWith("?") }
                .filter { expected == null || it.substringAfter('@').substringBefore('/') in expected || it.startsWith("?") }
            val literals = values[attr].orEmpty() + if (attr in setOf("enabled","clickable","focusable","checked")) listOf("true","false") else emptyList()
            return (literals + candidates).distinct().toTypedArray()
        }
        return catalog.filter { it.startsWith("android:") || it.startsWith("app:") ||
            it.startsWith("tools:") || it.startsWith("xmlns:") }.toTypedArray()
    }
}
