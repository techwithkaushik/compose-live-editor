package com.techwithkaushik.composeliveeditor.editor

import java.io.File

object ResourceOwnershipIndex {
    data class Key(val type: String, val name: String)
    data class Declaration(val module: String, val file: File, val sourceSet: String, val qualifier: String)
    data class Index(val declarations: Map<Key,List<Declaration>>) {
        fun owners(type: String, name: String): Set<String> =
            declarations[Key(type,name)].orEmpty().map { it.module }.toSet()
        fun conflicts(type: String, name: String, modules: Set<String>): List<Declaration> =
            declarations[Key(type,name)].orEmpty().filter { it.module in modules }
    }
    fun build(graph: ResourceModuleIndex.Graph): Index {
        val result = linkedMapOf<Key,MutableList<Declaration>>()
        var count = 0
        for (module in graph.modules.values) {
            val src = File(module.directory,"src")
            for (set in src.listFiles().orEmpty().filter { it.isDirectory }) {
                val res = File(set,"res")
                for (folder in res.listFiles().orEmpty().filter { it.isDirectory }) {
                    val type = folder.name.substringBefore('-')
                    for (file in folder.listFiles().orEmpty().filter { it.isFile }) {
                        require(++count <= 20000) { "Resource index limit exceeded" }
                        require(file.canonicalFile.toPath().startsWith(module.directory.toPath())) { "Resource escapes module" }
                        val declaration = Declaration(module.path,file,set.name,folder.name)
                        fun add(kind: String, name: String) {
                            if (name.matches(Regex("[A-Za-z_][A-Za-z0-9_.]*")))
                                result.getOrPut(Key(kind,name)) { mutableListOf() }.add(declaration)
                        }
                        if (type != "values") add(type,file.name.substringBefore('.'))
                        if (file.extension != "xml") continue
                        require(file.length() <= 2*1024*1024) { "Resource XML exceeds index limit" }
                        val xml = file.readText().replace(Regex("""<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?]]>"""), "")
                        Regex("""@\+id/([A-Za-z_]\w*)""").findAll(xml).forEach { add("id",it.groupValues[1]) }
                        if (type != "values") continue
                        val tags = Regex("""<([A-Za-z][\w-]*)\b([^<>]*)>""")
                        val attrs = Regex("""\b(name|type)\s*=\s*["']([^"']+)["']""")
                        for (tag in tags.findAll(xml)) {
                            val fields = attrs.findAll(tag.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
                            val name = fields["name"] ?: continue
                            val kind = when (tag.groupValues[1]) {
                                "item" -> fields["type"] ?: continue
                                "string-array","integer-array" -> "array"
                                "declare-styleable" -> "styleable"
                                "resources","public","eat-comment","skip" -> continue
                                else -> tag.groupValues[1]
                            }
                            add(kind,name)
                        }
                    }
                }
            }
        }
        return Index(result.mapValues { it.value.distinct() })
    }
}
