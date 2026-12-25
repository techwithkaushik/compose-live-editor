package com.techwithkaushik.composeliveeditor.editor

object XmlEditingAssist {
    data class Edit(val offset: Int, val text: String, val cursor: Int)
    fun closeTag(source: String, cursor: Int): Edit? {
        if (cursor !in 1..source.length || source[cursor-1] != '>') return null
        val start = source.lastIndexOf('<', cursor-1)
        if (start < 0) return null
        val tag = source.substring(start, cursor)
        val name = Regex("""^<([A-Za-z_][\w:.$-]*)(?:\s|>)""").find(tag)?.groupValues?.get(1) ?: return null
        if (tag.endsWith("/>") || tag.count { it == '"' } % 2 != 0 || tag.count { it == '\'' } % 2 != 0) return null
        val prefix = source.substring(0, start)
        if (prefix.lastIndexOf("<!--") > prefix.lastIndexOf("-->") ||
            prefix.lastIndexOf("<![CDATA[") > prefix.lastIndexOf("]]>")) return null
        if (source.substring(cursor).trimStart().startsWith("</$name>")) return null
        return Edit(cursor, "</$name>", cursor)
    }

    fun newline(source: String, cursor: Int): Edit? {
        if (cursor !in 1..source.length || source[cursor-1] != '\n') return null
        val previous = source.substring(0, cursor-1).substringAfterLast('\n')
        val indent = previous.takeWhile { it == ' ' || it == '\t' }
        val opening = Regex("""<([A-Za-z_][\w:.$-]*)(?:\s[^<>]*)?>\s*$""").find(previous)
        val extra = if (opening != null && !previous.trimEnd().endsWith("/>")) "    " else ""
        val closing = opening?.groupValues?.get(1)?.let { source.substring(cursor).startsWith("</$it>") } == true
        val insertion = indent + extra + if (closing) "\n"+indent else ""
        if (insertion.isEmpty()) return null
        return Edit(cursor, insertion, cursor + indent.length + extra.length)
    }
}
