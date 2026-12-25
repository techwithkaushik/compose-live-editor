package com.techwithkaushik.composeliveeditor.editor

import java.io.File

object XmlDefinitionFinder {
    data class Target(val file: File, val line: Int)
    fun find(workspace: File, source: String, cursor: Int): List<Target> {
        val pos = cursor.coerceIn(0, source.length)
        val token = Regex("""@(?:\+)?[A-Za-z_]+/[A-Za-z0-9_.]+|</?[A-Za-z_][A-Za-z0-9_.$]*""")
            .findAll(source).firstOrNull { pos in it.range.first..(it.range.last+1) }?.value ?: return emptyList()
        val root = workspace.canonicalFile.toPath()
        val files = workspace.walkTopDown().maxDepth(16)
            .onEnter { it.name !in setOf(".git", ".gradle", "build") && it.canonicalFile.toPath().startsWith(root) }
            .filter { it.isFile && it.length() <= 2*1024*1024 && it.canonicalFile.toPath().startsWith(root) }.take(12000)
        val result = mutableListOf<Target>()
        for (file in files) {
            if (result.size >= 50) break
            val folder = file.parentFile ?: continue
            if (token.startsWith("@")) {
                val type = token.substringBefore('/').removePrefix("@").removePrefix("+")
                val name = token.substringAfter('/')
                if (folder.parentFile?.name != "res") continue
                if (folder.name.substringBefore('-') == type && file.nameWithoutExtension.removeSuffix(".9") == name) {
                    result.add(Target(file, 1))
                } else if (file.extension == "xml" && (folder.name.startsWith("values") || type == "id")) {
                    val text = file.readText()
                    val pattern = if (type == "id") Regex("""@\+id/"""+Regex.escape(name)+"""(?![\w.])""")
                    else Regex("""<(?:item|"""+Regex.escape(type)+""")\b[^>]*\bname\s*=\s*["']"""+Regex.escape(name)+"""["'][^>]*>""")
                    pattern.findAll(text).forEach { result.add(Target(file, text.take(it.range.first).count { c -> c == '\n' } + 1)) }
                }
            } else if (file.extension in setOf("kt","java")) {
                val widget = token.trimStart('<','/')
                val text = file.readText()
                val pkg = Regex("""\bpackage\s+([\w.]+)""").find(text)?.groupValues?.get(1)
                if ('.' in widget && pkg != widget.substringBeforeLast('.')) continue
                val match = Regex("""\bclass\s+"""+Regex.escape(widget.substringAfterLast('.'))+"""\b""").find(text) ?: continue
                result.add(Target(file, text.take(match.range.first).count { it == '\n' } + 1))
            }
        }
        return result.distinct().take(50)
    }
}
