package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

object XmlArchiveSymbols {
    fun collect(files: List<File>): Set<String> {
        val symbols = linkedSetOf<String>()
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        fun className(path: String) {
            if (!path.endsWith(".class") || '$' in path || path.startsWith("META-INF/")) return
            val name = path.removeSuffix(".class").replace('/', '.')
            if (name.substringAfterLast('.').matches(Regex("[A-Z][A-Za-z0-9_]*"))) symbols.add(name)
        }
        files.distinct().take(512).forEach { file ->
            runCatching {
                ZipFile(file).use { zip ->
                    val entries = zip.entries()
                    var count = 0
                    while (entries.hasMoreElements() && count++ < 100000) {
                        val entry = entries.nextElement()
                        val path = entry.name
                        if (file.extension == "jar") className(path)
                        if (file.extension == "aar" && (path == "classes.jar" || path.startsWith("libs/") && path.endsWith(".jar"))) {
                            if (entry.size !in 1..(64L * 1024 * 1024)) continue
                            ZipInputStream(zip.getInputStream(entry)).use { nested ->
                                var total = 0L
                                val buffer = ByteArray(8192)
                                repeat(50000) {
                                    val item = nested.nextEntry ?: return@use
                                    className(item.name)
                                    while (true) {
                                        val n = nested.read(buffer)
                                        if (n < 0) break
                                        total += n
                                        require(total <= 128L * 1024 * 1024)
                                    }
                                }
                            }
                        }
                        if (path == "R.txt" && entry.size in 1..1048576) {
                            zip.getInputStream(entry).bufferedReader().useLines { lines ->
                                lines.forEach { line ->
                                    val parts = line.trim().split(Regex("\\s+"))
                                    if (parts.size >= 3 && parts[0] == "int" && parts[1] != "styleable") {
                                        symbols.add("@"+parts[1]+"/"+parts[2])
                                        if (parts[1] == "attr") symbols.add("app:"+parts[2])
                                    }
                                }
                            }
                        }
                        if (path.startsWith("res/values") && path.endsWith(".xml") && entry.size in 1..1048576) {
                            zip.getInputStream(entry).use { input ->
                                val nodes = factory.newDocumentBuilder().parse(input).getElementsByTagName("attr")
                                for (i in 0 until nodes.length) {
                                    val node = nodes.item(i) as? org.w3c.dom.Element ?: continue
                                    val name = node.getAttribute("name")
                                    if (name.isNotBlank()) symbols.add(if (':' in name) name else "app:$name")
                                }
                            }
                        }
                    }
                }
            }
        }
        return symbols
    }
}
