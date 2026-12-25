package com.techwithkaushik.composeliveeditor.editor

import java.io.File

object XmlReferenceFinder {
    data class Reference(val file: File, val line: Int, val column: Int, val preview: String)
    private val token = Regex("""@\+?([A-Za-z_][\w]*)/([A-Za-z_][\w.]*)""")
    fun find(workspace: File, source: String, cursor: Int, activeFile: File?): List<Reference> {
        val selected = token.findAll(source).firstOrNull { cursor in it.range.first..(it.range.last+1) } ?: return emptyList()
        val type = Regex.escape(selected.groupValues[1])
        val name = Regex.escape(selected.groupValues[2])
        val javaName = Regex.escape(selected.groupValues[2].replace('.', '_'))
        val xml = Regex("""@\+?"""+type+"/"+name+"""(?![\w.])""")
        val code = Regex("""\bR\s*\.\s*"""+type+"""\s*\.\s*"""+javaName+"""\b""")
        val root = workspace.canonicalFile.toPath()
        val result = mutableListOf<Reference>()
        val files = workspace.walkTopDown().maxDepth(16)
            .onEnter { it.name !in setOf(".git", ".gradle", "build") && it.canonicalFile.toPath().startsWith(root) }
            .filter { it.isFile && it.extension in setOf("xml","java","kt") && it.length() <= 2*1024*1024 && it.canonicalFile.toPath().startsWith(root) }.take(12000)
        for (file in files) {
            val content = if (file == activeFile) source else runCatching { file.readText() }.getOrNull() ?: continue
            val pattern = if (file.extension == "xml") xml else code
            content.lineSequence().forEachIndexed { index, line ->
                pattern.findAll(line).forEach { match ->
                    if (result.size < 500) result.add(Reference(file,index+1,match.range.first+1,line.trim().take(240)))
                }
            }
            if (result.size >= 500) break
        }
        return result
    }
}
