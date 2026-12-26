package com.techwithkaushik.composeliveeditor.editor

/** Shared lexical reference scanner for resource indexing and refactoring. */
internal object XmlResourceTokens {
    val resourceReference = Regex("""(@\+?|\?)(?:([*]?[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*):)?(id|attr|string|color|dimen|bool|integer|plurals|array|style|layout|drawable|mipmap|font|menu|anim|animator|xml|raw|navigation)/([A-Za-z_][A-Za-z0-9_.]*)(?![\w.])""")
    val shorthandTheme = Regex("""(?<![^"'\s>])(\?)(?:([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*):)?([A-Za-z_]\w*)(?=["'\s<]|$)""")
    fun protectedXml(source: String) = Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>|<\?[\s\S]*?\?>""").findAll(source).map { it.range }.toList()
    fun isReference(source: String, match: MatchResult, protected: List<IntRange>): Boolean {
        if (protected.any { match.range.first in it }) return false
        // Android XML resource text can escape @ or ? with a backslash.
        var index = match.range.first-1
        while (index >= 0 && source[index] == '\\') index--
        return (match.range.first-index-1)%2 == 0
    }
    fun declaredIds(source: String): Sequence<String> {
        val protected = protectedXml(source)
        return resourceReference.findAll(source).filter {
            it.groupValues[1] == "@+" && it.groupValues[2].isEmpty() &&
                it.groupValues[3] == "id" && isReference(source,it,protected)
        }.map { it.groupValues[4] }.filter { it.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) }
    }
}
