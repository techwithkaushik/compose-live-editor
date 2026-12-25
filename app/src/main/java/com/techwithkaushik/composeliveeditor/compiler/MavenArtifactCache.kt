package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Blocking artifact transport. Only configure trusted HTTPS repositories. */
class MavenArtifactCache(
    private val root: File,
    private val repositories: List<String> = DEFAULT_REPOSITORIES
) {
    companion object {
        val DEFAULT_REPOSITORIES = listOf(
        "https://dl.google.com/dl/android/maven2",
        "https://repo.maven.apache.org/maven2",
        "https://jitpack.io"
        )
    }
    data class Coordinate(val group: String, val artifact: String, val version: String) {
        init {
            require(group.split('.').all { it.matches(Regex("[A-Za-z0-9_-]+")) })
            require(listOf(artifact, version).all {
                it.matches(Regex("[A-Za-z0-9_.+-]+")) && it != "." && it != ".."
            })
        }
        fun path(extension: String): String {
            require(extension.matches(Regex("[a-z0-9]+")))
            return group.replace('.', '/') + "/$artifact/$version/$artifact-$version.$extension"
        }
    }

    @Synchronized
    fun fetch(coordinate: Coordinate, extension: String, offline: Boolean = false): File {
        val path = coordinate.path(extension)
        val errors = mutableListOf<String>()
        for (repository in repositories) {
            val base = repository.trimEnd('/')
            val uri = java.net.URI(base)
            require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) { "Invalid HTTPS Maven repository: $base" }
            val key = MessageDigest.getInstance("SHA-256").digest(base.toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            val target = File(File(root, key), path)
            if (target.isFile && target.length() > 0) return target
            if (offline) continue
            target.parentFile?.mkdirs()
            val temp = File.createTempFile("artifact-", ".part", target.parentFile)
            try {
                val connection = URL("$base/$path").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 15000
                    connection.readTimeout = 30000
                    connection.instanceFollowRedirects = false
                    if (connection.responseCode != 200) {
                        throw IOException("HTTP ${connection.responseCode}")
                    }
                    connection.inputStream.use { input ->
                        temp.outputStream().use { output ->
                            val buffer = ByteArray(32768)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > 256L * 1024 * 1024) throw IOException("Artifact exceeds size limit")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    if (temp.length() == 0L) throw IOException("Empty artifact")
                    if (connection.contentLengthLong >= 0 && temp.length() != connection.contentLengthLong) {
                        throw IOException("Incomplete artifact")
                    }
                    if (!temp.renameTo(target)) throw IOException("Cannot publish cached artifact")
                    return target
                } finally {
                    connection.disconnect()
                }
            } catch (e: IOException) {
                errors.add("$base: ${e.message}")
            } finally {
                temp.delete()
            }
        }
        throw IOException("Artifact unavailable: $path (offline=$offline)\n" + errors.joinToString("\n"))
    }
}
