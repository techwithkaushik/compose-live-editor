package com.techwithkaushik.composeliveeditor.editor

import java.io.File

object XmlResourceRename {
    data class Change(val file: File, val before: String, val after: String)
    data class Plan(val oldName: String, val newName: String, val changes: List<Change>)
    fun plan(workspace: File, source: String, cursor: Int, active: File?, newName: String): Plan {
        require(Regex("[a-zA-Z_][a-zA-Z0-9_]*").matches(newName)) { "Invalid resource identifier" }
        val selected = Regex("""@\+?(id|string|color|dimen|bool|integer)/([A-Za-z_][A-Za-z0-9_]*)""").findAll(source)
            .firstOrNull { cursor in it.range.first..(it.range.last+1) } ?: error("Select a supported resource reference")
        val type = selected.groupValues[1]
        val old = selected.groupValues[2]
        require(old != newName) { "Name is unchanged" }
        val root = workspace.canonicalFile.toPath()
        val changes = mutableListOf<Change>()
        var declaration = false
        val oldPattern = Regex("""(@\+?${type}/)"""+Regex.escape(old)+"""(?![\w.])""")
        val newPattern = Regex("""@\+?${type}/"""+Regex.escape(newName)+"""(?![\w.])""")
        val codeOld = Regex("""\bR\s*\.\s*${type}\s*\.\s*"""+Regex.escape(old)+"""\b""")
        val files = workspace.walkTopDown().maxDepth(16)
            .onEnter { it.name !in setOf(".git", ".gradle", "build") && it.canonicalFile.toPath().startsWith(root) }
            .filter { it.isFile && it.extension in setOf("xml","kt","java") }.take(12001).toList()
        require(files.size <= 12000) { "Workspace exceeds rename scan limit" }
        for (file in files) {
            require(file.canonicalFile.toPath().startsWith(root) && file.length() <= 2*1024*1024) { "Unsafe or oversized source file" }
            val before = if (file == active) source else file.readText()
            if (file.extension != "xml") {
                require(!codeOld.containsMatchIn(before)) { "Code references require manual rename: "+file.name }
                continue
            }
            require(!newPattern.containsMatchIn(before)) { "Target ID already exists or is referenced: "+file.name }
            if (type == "id") require(!Regex("""<item\b[^>]*\btype\s*=\s*["']id["'][^>]*>""").containsMatchIn(before)) { "Explicit ID declarations require manual review" }
            val protected = Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>""").findAll(before).map { it.range }.toList()
            var after = oldPattern.replace(before) { match ->
                if (protected.any { match.range.first in it }) match.value
                else {
                    if (type == "id" && match.value.startsWith("@+")) declaration = true
                    match.groupValues[1]+newName
                }
            }
            if (type != "id" && file.parentFile?.name?.substringBefore('-') == "values" && file.parentFile?.parentFile?.name == "res") {
                val declarationPattern = Regex("""(<"""+type+"""\b[^<>]*?\bname\s*=\s*["'])"""+Regex.escape(old)+"""(["'])""")
                val collision = Regex("""<"""+type+"""\b[^<>]*?\bname\s*=\s*["']"""+Regex.escape(newName)+"""["']""")
                require(!collision.containsMatchIn(before)) { "Target resource already declared: "+file.name }
                require(!Regex("""<item\b[^<>]*\btype\s*=\s*["']"""+type+"""["']""").containsMatchIn(before)) { "Generic item declarations require manual review" }
                after = declarationPattern.replace(after) { match ->
                    val prefix = after.substring(0, match.range.first)
                    if (prefix.lastIndexOf("<!--") > prefix.lastIndexOf("-->") ||
                        prefix.lastIndexOf("<![CDATA[") > prefix.lastIndexOf("]]>")) match.value
                    else { declaration = true; match.groupValues[1]+newName+match.groupValues[2] }
                }
            }
            if (after != before) changes.add(Change(file,before,after))
        }
        require(declaration && changes.isNotEmpty()) { "No local resource declaration found" }
        return Plan(old,newName,changes)
    }
    @Synchronized fun apply(plan: Plan) {
        require(plan.changes.all { it.file.readText() == it.before }) { "Files changed; regenerate rename preview" }
        val written = mutableListOf<Change>()
        try {
            for (change in plan.changes) {
                written.add(change)
                change.file.writeText(change.after)
            }
        } catch (failure: Exception) {
            for (change in written.asReversed()) {
                try { change.file.writeText(change.before) } catch (rollback: Exception) { failure.addSuppressed(rollback) }
            }
            throw failure
        }
    }
}
