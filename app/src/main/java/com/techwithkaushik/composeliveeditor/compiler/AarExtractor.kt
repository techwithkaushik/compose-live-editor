package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

class AarExtractor {
    data class Library(val directory: File) {
        val manifest: File get() = File(directory, "AndroidManifest.xml")
        val resources: File? get() = File(directory, "res").takeIf { it.isDirectory }
        val assets: File? get() = File(directory, "assets").takeIf { it.isDirectory }
        val nativeLibraries: File? get() = File(directory, "jni").takeIf { it.isDirectory }
        val symbols: File? get() = File(directory, "R.txt").takeIf { it.isFile }
        val jars: List<File> get() = listOf(File(directory, "classes.jar")).filter { it.isFile } +
            (File(directory, "libs").listFiles()?.filter { it.isFile && it.extension == "jar" }
                ?.sortedBy { it.name } ?: emptyList())
    }

    fun extract(archive: File, destination: File): Library {
        require(archive.isFile)
        require(!destination.exists()) { "Extraction destination must be new" }
        check(destination.mkdirs())
        val root = destination.canonicalFile
        try {
            ZipFile(archive).use { zip ->
                val entries = zip.entries()
                val seen = HashSet<String>()
                var total = 0L
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (seen.size >= 50000) throw IOException("Too many archive entries")
                    val output = File(root, entry.name).canonicalFile
                    if (!output.path.startsWith(root.path + File.separator) || !seen.add(output.path)) {
                        throw IOException("Invalid archive entry: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        output.mkdirs()
                        continue
                    }
                    output.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        output.outputStream().use { stream ->
                            val buffer = ByteArray(32768)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > 512L * 1024 * 1024) throw IOException("AAR exceeds extraction limit")
                                stream.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
            val library = Library(root)
            if (!library.manifest.isFile) throw IOException("AAR has no AndroidManifest.xml")
            return library
        } catch (e: Exception) {
            root.deleteRecursively()
            throw e
        }
    }
}
