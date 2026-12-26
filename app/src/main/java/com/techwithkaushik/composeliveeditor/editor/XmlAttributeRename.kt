package com.techwithkaushik.composeliveeditor.editor

object XmlAttributeRename {
    // Preserve lexical XML formatting; only edit attributes in unambiguous res-auto scopes.
    fun rewrite(source: String, old: String, replacement: String): String =
        rewriteScoped(source,old,replacement) { namespace ->
            require(namespace.isEmpty()) { "Package-specific attribute namespace requires manual review: "+namespace }
            true
        }

    fun rewriteScoped(source: String, old: String, replacement: String, resolvesToTarget: (String) -> Boolean): String {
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
                    val namespace = when {
                        uri == "http://schemas.android.com/apk/res-auto" -> ""
                        uri == "http://schemas.android.com/apk/res/android" -> continue
                        uri.startsWith("http://schemas.android.com/apk/res/") -> uri.substringAfterLast('/')
                        else -> continue
                    }
                    if (!resolvesToTarget(namespace)) continue
                    require(attrs.none {
                        val candidate = it.groupValues[1]
                        val candidateUri = scope[candidate.substringBefore(':')]
                        candidate.substringAfter(':') == replacement && candidateUri != null &&
                            (candidateUri == uri || candidateUri == "http://schemas.android.com/apk/res-auto" ||
                                candidateUri.startsWith("http://schemas.android.com/apk/res/") &&
                                candidateUri != "http://schemas.android.com/apk/res/android" &&
                                resolvesToTarget(candidateUri.substringAfterLast('/')))
                    }) { "Attribute collision in XML tag" }
                    val range = attr.groups[1]!!.range
                    edits.add((range.last-old.length+1)..range.last)
                }
                if (!tag.endsWith("/>")) scopes.add(scope)
                var result = tag
                for (range in edits.asReversed()) result = result.replaceRange(range, replacement)
                result
            }
        }.also { require(scopes.size == 1) { "Unclosed XML element" } }
    }
}
