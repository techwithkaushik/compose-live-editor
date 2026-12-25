package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.io.IOException

class AssetMerger {
    /** Inputs are ordered from lowest to highest priority. */
    fun merge(inputs: List<File>, destination: File): File {
        require(!destination.exists())
        check(destination.mkdirs())
        val root = destination.canonicalFile
        try {
            for (input in inputs) {
                require(input.isDirectory)
                val source = input.canonicalFile
                for (file in source.walkTopDown().onEnter {
                    !java.nio.file.Files.isSymbolicLink(it.toPath())
                }) {
                    if (java.nio.file.Files.isSymbolicLink(file.toPath())) {
                        throw IOException("Symbolic link in assets: $file")
                    }
                    if (!file.isFile) continue
                    val target = File(root, file.relativeTo(source).path).canonicalFile
                    if (!target.path.startsWith(root.path + File.separator)) {
                        throw IOException("Asset escapes output directory: $file")
                    }
                    target.parentFile?.mkdirs()
                    file.copyTo(target, overwrite = true)
                }
            }
            return root
        } catch (e: Exception) {
            root.deleteRecursively()
            throw e
        }
    }
}
