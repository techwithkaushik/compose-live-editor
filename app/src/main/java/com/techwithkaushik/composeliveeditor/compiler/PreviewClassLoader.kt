package com.techwithkaushik.composeliveeditor.compiler

import android.os.Build
import dalvik.system.InMemoryDexClassLoader
import dalvik.system.DexClassLoader
import java.io.File
import java.nio.ByteBuffer

/** Loads trusted preview code only; a class loader is not a security sandbox. */
class PreviewClassLoader(private val parent: ClassLoader) : AndroidPreviewRuntimeBackend {
    override val backendId = "android-preview-classloader"

    fun create(dexFiles: List<File>, optimizedDirectory: File, nativeDirectory: File? = null): ClassLoader {
        if (dexFiles.isEmpty()) return parent
        require(dexFiles.all { it.isFile && it.length() > 0 })
        if (nativeDirectory != null) {
            require(nativeDirectory.isDirectory)
            if (Build.VERSION.SDK_INT >= 29) {
                val buffers = dexFiles.map { ByteBuffer.wrap(it.readBytes()) }.toTypedArray()
                return InMemoryDexClassLoader(buffers, nativeDirectory.absolutePath, parent)
            }
            check(optimizedDirectory.isDirectory || optimizedDirectory.mkdirs())
            return DexClassLoader(dexFiles.joinToString(File.pathSeparator) { it.absolutePath },
                optimizedDirectory.absolutePath, nativeDirectory.absolutePath, parent)
        }
        if (Build.VERSION.SDK_INT >= 27) {
            val buffers = dexFiles.map { ByteBuffer.wrap(it.readBytes()) }.toTypedArray()
            return InMemoryDexClassLoader(buffers, parent)
        }
        if (dexFiles.size == 1) {
            return InMemoryDexClassLoader(ByteBuffer.wrap(dexFiles.single().readBytes()), parent)
        }
        check(optimizedDirectory.isDirectory || optimizedDirectory.mkdirs())
        return DexClassLoader(
            dexFiles.joinToString(File.pathSeparator) { it.absolutePath },
            optimizedDirectory.absolutePath, null, parent
        )
    }

    override fun load(
        artifact: DexArtifact,
        previewEntryPoint: String,
        optimizedDirectory: File
    ): PreviewRuntimeLoadResult {
        return try {
            val loader = create(artifact.dexFiles, optimizedDirectory)
            val entry = Class.forName(artifact.previewClassName, false, loader)
            PreviewRuntimeLoadResult.Success(LoadedPreview(entry, loader))
        } catch (failure: Exception) {
            PreviewRuntimeLoadResult.Failure(listOf(CompilerDiagnostic(
                failure.message ?: failure.javaClass.simpleName
            )))
        } catch (failure: LinkageError) {
            PreviewRuntimeLoadResult.Failure(listOf(CompilerDiagnostic(
                failure.message ?: failure.javaClass.simpleName
            )))
        }
    }
}
