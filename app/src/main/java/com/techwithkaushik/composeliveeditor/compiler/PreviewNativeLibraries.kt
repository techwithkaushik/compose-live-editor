package com.techwithkaushik.composeliveeditor.compiler

import android.os.Build
import android.os.Process
import java.io.File

class PreviewNativeLibraries {
    private fun readChunk(input: java.io.InputStream, buffer: ByteArray): Int {
        var count = 0
        while (count < buffer.size) {
            val n = input.read(buffer, count, buffer.size - count)
            if (n < 0) break
            count += n
        }
        return count
    }

    fun prepare(roots: List<File>, destination: File): File? {
        if (roots.isEmpty()) return null
        val supported = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        require(roots.all { it.isDirectory })
        val nonempty = roots.filter { root -> root.walkTopDown().any { it.isFile && it.extension == "so" } }
        if (nonempty.isEmpty()) return null
        val abi = supported.firstOrNull { candidate ->
            nonempty.all { root -> File(root, candidate).listFiles()?.any { it.isFile && it.extension == "so" } == true }
        } ?: error("No common JNI ABI for preview process: ${supported.joinToString()}")
        check(destination.mkdirs())
        for (root in nonempty) {
            for (source in File(root, abi).listFiles().orEmpty().filter { it.isFile && it.extension == "so" }) {
                require(source.name.matches(Regex("lib[A-Za-z0-9_.+-]+\\.so")))
                val target = File(destination, source.name)
                if (target.exists()) {
                    check(source.length() == target.length() && source.inputStream().use { a ->
                        target.inputStream().use { b ->
                            val x = ByteArray(8192)
                            val y = ByteArray(8192)
                            var equal = true
                            while (true) {
                                val n = readChunk(a, x)
                                val m = readChunk(b, y)
                                if (n != m || !x.copyOf(n).contentEquals(y.copyOf(m))) { equal = false; break }
                                if (n == 0) break
                            }
                            equal
                        }
                    }) { "Conflicting JNI library: ${source.name}" }
                } else {
                    source.copyTo(target)
                }
            }
        }
        return destination
    }
}
