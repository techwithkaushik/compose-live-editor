package com.techwithkaushik.composeliveeditor.editor

import java.io.DataInputStream
import java.io.InputStream

internal class XmlClassHierarchy {
    private data class Node(val parent: String?, val flags: Int)
    private val nodes = HashMap<String, Node>()

    fun read(input: InputStream) {
        val data = DataInputStream(input)
        if (data.readInt() != 0xCAFEBABE.toInt()) return
        data.readUnsignedShort()
        data.readUnsignedShort()
        val count = data.readUnsignedShort()
        val strings = arrayOfNulls<String>(count)
        val classes = IntArray(count)
        var i = 1
        while (i < count) {
            when (data.readUnsignedByte()) {
                1 -> strings[i] = data.readUTF()
                7 -> classes[i] = data.readUnsignedShort()
                3, 4 -> data.readInt()
                5, 6 -> { data.readLong(); i++ }
                8, 16, 19, 20 -> data.readUnsignedShort()
                9, 10, 11, 12, 17, 18 -> data.readInt()
                15 -> { data.readUnsignedByte(); data.readUnsignedShort() }
                else -> return
            }
            i++
        }
        val flags = data.readUnsignedShort()
        fun name(index: Int): String? = classes.getOrNull(index)?.let { strings.getOrNull(it) }
        val self = name(data.readUnsignedShort()) ?: return
        val parent = name(data.readUnsignedShort())
        nodes[self] = Node(parent, flags)
    }

    fun widgets(): Set<String> = nodes.keys.filter { name ->
        val node = nodes.getValue(name)
        if (node.flags and 0x0601 != 1 || '$' in name) return@filter false
        val seen = HashSet<String>()
        var current: String? = name
        while (current != null && seen.add(current)) {
            if (current == "android/view/View") return@filter true
            current = nodes[current]?.parent
        }
        false
    }.map { it.replace('/', '.') }.toSet()
}
