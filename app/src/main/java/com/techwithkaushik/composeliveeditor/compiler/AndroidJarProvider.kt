package com.techwithkaushik.composeliveeditor.compiler

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile

class AndroidJarProvider(private val sdkDirectory: File, private val assets: android.content.res.AssetManager? = null) {
    @Synchronized
    fun requirePlatform(api: Int): File {
        require(api >= 26)
        val jar = File(sdkDirectory, "platforms/android-$api/android.jar")
        if (runCatching { validate(jar) }.isFailure && assets != null) {
            val prefix = "preview-sdk/android-$api"
            val checksum = assets.open("$prefix/android.jar.sha256").bufferedReader().use { it.readText().trim() }
            check(sdkDirectory.isDirectory || sdkDirectory.mkdirs())
            val temp = File.createTempFile("bundled-platform-", ".jar", sdkDirectory)
            try {
                assets.open("$prefix/android.jar").use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                return install(api, temp, checksum)
            } finally { temp.delete() }
        }
        validate(jar)
        return jar
    }

    @Synchronized
    fun install(api: Int, source: File, expectedSha256: String): File {
        require(api >= 26)
        require(expectedSha256.matches(Regex("[a-fA-F0-9]{64}")))
        val target = File(sdkDirectory, "platforms/android-$api/android.jar")
        target.parentFile?.mkdirs()
        val temp = File.createTempFile("platform-", ".jar", target.parentFile)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(32768)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) throw IOException("Platform checksum mismatch")
            validate(temp)
            java.nio.file.Files.move(temp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally {
            temp.delete()
        }
    }

    private fun validate(jar: File) {
        if (!jar.isFile) throw IOException("Android platform JAR missing: $jar")
        ZipFile(jar).use {
            for (entry in listOf("android/view/View.class", "android/content/Context.class", "resources.arsc")) {
                if (it.getEntry(entry) == null) throw IOException("Invalid platform JAR: missing $entry")
            }
        }
    }
}
