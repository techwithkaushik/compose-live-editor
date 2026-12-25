package com.techwithkaushik.composeliveeditor.compiler

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

class PreviewLibraryStore(private val context: Context, workspace: File) {
    private val key = MessageDigest.getInstance("SHA-256")
        .digest(workspace.canonicalPath.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private val directory = File(context.filesDir, "preview-libraries/$key")

    fun list(): List<File> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.extension in setOf("aar", "jar") }.sortedBy { it.name }

    @Synchronized
    fun import(uri: Uri): File {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: error("Cannot determine library filename")
        require(name.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_. -]*[.](aar|jar)"))) { "Select an AAR or JAR file with a valid filename" }
        check(directory.isDirectory || directory.mkdirs())
        val target = File(directory, name)
        require(!target.exists()) { "Library already imported: $name" }
        val temp = File.createTempFile("import-", ".part", directory)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open library")
            input.use { source ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(32768)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 256L * 1024 * 1024) { "Library exceeds 256 MiB" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            ZipFile(temp).use { zip ->
                require(zip.size() > 0) { "Empty library archive" }
                if (target.extension == "aar") require(zip.getEntry("AndroidManifest.xml") != null) { "Invalid AAR manifest" }
            }
            check(temp.renameTo(target)) { "Cannot save imported library" }
            return target
        } finally { temp.delete() }
    }

    @Synchronized
    fun remove(file: File) {
        require(file.canonicalFile.parentFile == directory.canonicalFile && file.extension in setOf("aar", "jar"))
        check(file.delete() || !file.exists()) { "Cannot remove library" }
    }
}
