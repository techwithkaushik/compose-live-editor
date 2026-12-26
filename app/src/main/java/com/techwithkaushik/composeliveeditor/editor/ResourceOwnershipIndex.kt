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
        val bareMembers = linkedMapOf<String,MutableList<Declaration>>()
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
                        val raw = file.readText()
                        if (type != "raw") XmlResourceTokens.declaredIds(raw).forEach { add("id",it) }
                        if (type != "values") continue
                        for (symbol in ValueResourceSymbols.scan(raw)) {
                            if (symbol.kind == ValueResourceSymbols.Kind.DECLARATION) {
                                add(symbol.type,symbol.name)
                                if (symbol.type == "styleable") add("styleable",symbol.name.replace('.', '_'))
                            }
                            if (symbol.kind == ValueResourceSymbols.Kind.STYLEABLE_MEMBER) {
                                if (':' !in symbol.name && symbol.name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                                    if (symbol.explicitAttribute) add("attr",symbol.name)
                                    else bareMembers.getOrPut(symbol.name) { mutableListOf() }.add(declaration)
                                }
                                ValueResourceSymbols.generatedField(symbol)?.let { add("styleable",it) }
                            }
                        }
                    }
                }
            }
        }
        // A format-less styleable member has no independent ownership when it
        // refers to an explicit attribute. Infer ownership only if the entire
        // indexed workspace has one possible declaring module and no explicit attr.
        for ((name,declarations) in bareMembers) {
            val key = Key("attr",name)
            if (key !in result && declarations.map { it.module }.distinct().size == 1)
                result[key] = declarations
        }
        return Index(result.mapValues { it.value.distinct() })
    }
}
