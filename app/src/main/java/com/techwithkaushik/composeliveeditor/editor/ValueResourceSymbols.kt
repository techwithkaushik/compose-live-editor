package com.techwithkaushik.composeliveeditor.editor

/**
 * Lexical values XML symbol scanner. Keeps name offsets so rename never
 * reserializes XML, alters resource IDs, or mistakes a style item for a resource.
 */
object ValueResourceSymbols {
    enum class Kind { DECLARATION, METADATA }
    data class Symbol(val type: String, val name: String, val nameRange: IntRange, val kind: Kind)
    private data class Frame(val tag: String, val type: String?)
    private val tokens = Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>|<\?[\s\S]*?\?>|<!DOCTYPE\b[^>]*>|</?[A-Za-z_][\w:.-]*(?:[^<>"']|"[^"]*"|'[^']*')*>""")
    private val tagName = Regex("""^</?([A-Za-z_][\w:.-]*)""")
    private val attribute = Regex("""\s+([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val groups = setOf("public-group","staging-public-group","staging-public-group-final")
    private val metadata = setOf("public","java-symbol","add-resource")

    fun scan(source: String): List<Symbol> {
        val result = mutableListOf<Symbol>()
        val stack = mutableListOf<Frame>()
        for (token in tokens.findAll(source)) {
            val text = token.value
            require(!text.startsWith("<!DOCTYPE")) { "Values XML document types require manual review" }
            if (text.startsWith("<!") || text.startsWith("<?")) continue
            val tag = tagName.find(text)?.groupValues?.get(1) ?: continue
            if (text.startsWith("</")) {
                require(stack.lastOrNull()?.tag == tag) { "Malformed values XML element: "+tag }
                stack.removeAt(stack.lastIndex)
                continue
            }
            val attrs = attribute.findAll(text).associate { attr ->
                attr.groupValues[1] to requireNotNull(attr.groups[2] ?: attr.groups[3])
            }
            val name = attrs["name"]
            val type = attrs["type"]?.value
            val parent = stack.lastOrNull()
            val topLevel = stack.size == 1 && parent?.tag == "resources"
            val kindAndType: Pair<Kind,String?>? = when {
                topLevel && tag in metadata -> Kind.METADATA to type
                stack.size == 2 && parent?.tag?.let { it in groups } == true && tag == "public" -> Kind.METADATA to (type ?: parent?.type)
                stack.map { it.tag } == listOf("resources","overlayable","policy") && tag == "item" -> Kind.METADATA to type
                topLevel && tag == "item" -> Kind.DECLARATION to type
                topLevel && (tag in setOf("resources","eat-comment","skip","overlayable") || tag in groups) -> null
                topLevel && tag in setOf("string-array","integer-array") -> Kind.DECLARATION to "array"
                topLevel && tag == "declare-styleable" -> Kind.DECLARATION to "styleable"
                topLevel -> Kind.DECLARATION to tag
                stack.size == 2 && parent?.tag == "style" && tag == "item" -> Kind.METADATA to "attr"
                stack.size == 2 && parent?.tag == "declare-styleable" && tag == "attr" -> Kind.DECLARATION to "attr"
                else -> null
            }
            if (name != null && kindAndType != null) {
                val (kind,symbolType) = kindAndType
                require(!symbolType.isNullOrBlank()) { "Missing type for values XML symbol: "+name.value }
                val range = (token.range.first+name.range.first)..(token.range.first+name.range.last)
                result.add(Symbol(symbolType,name.value,range,kind))
            }
            if (!text.endsWith("/>")) stack.add(Frame(tag,type))
        }
        require(stack.isEmpty()) { "Unclosed values XML element" }
        return result
    }
}
