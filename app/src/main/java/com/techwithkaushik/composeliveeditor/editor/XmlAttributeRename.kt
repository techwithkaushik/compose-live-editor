package com.techwithkaushik.composeliveeditor.editor

object XmlAttributeRename {
    // Preserve lexical XML formatting; only edit attributes in unambiguous res-auto scopes.
    fun rewrite(source: String, old: String, replacement: String): String {
        val tokens = Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>|<\?[\s\S]*?\?>|</?[\w:.-]+(?:[^<>"']|"[^"]*"|'[^']*')*>""")
        val attribute = Regex("""\s+([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        val scopes = mutableListOf<Map<String,String>>(emptyMap())
        return tokens.replace(source) { token ->
            val tag = token.value
            if (tag.startsWith("<!") || tag.startsWith("<?")) tag
            else if (tag.startsWith("</")) {
                require(scopes.size > 1) { "Malformed XML scope" }
                scopes.removeAt(scopes.lastIndex)
                tag
            } else {
                val attrs = attribute.findAll(tag).toList()
                val scope = scopes.last().toMutableMap()
                for (attr in attrs) {
                    val name = attr.groupValues[1]
                    if (name.startsWith("xmlns:")) scope[name.substringAfter(':')] =
                        attr.groups[2]?.value ?: attr.groupValues[3]
                }
                val edits = mutableListOf<IntRange>()
                for (attr in attrs) {
                    val name = attr.groupValues[1]
                    if (name.startsWith("xmlns:") || ':' !in name || name.substringAfter(':') != old) continue
                    val uri = scope[name.substringBefore(':')]
                    require(uri != null) { "Unbound XML namespace: "+name }
                    if (uri == "http://schemas.android.com/apk/res-auto") {
                        require(attrs.none { it.groupValues[1].substringAfter(':') == replacement &&
                            scope[it.groupValues[1].substringBefore(':')] == uri }) { "Attribute collision in XML tag" }
                        val range = attr.groups[1]!!.range
                        edits.add((range.last-old.length+1)..range.last)
                    } else if (uri.startsWith("http://schemas.android.com/apk/res/") &&
                        uri != "http://schemas.android.com/apk/res/android") {
                        error("Package-specific attribute namespace requires manual review: "+uri)
                    }
                }
                if (!tag.endsWith("/>")) scopes.add(scope)
                var result = tag
                for (range in edits.asReversed()) result = result.replaceRange(range, replacement)
                result
            }
        }.also { require(scopes.size == 1) { "Unclosed XML element" } }
    }
}
