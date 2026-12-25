package com.techwithkaushik.composeliveeditor.compiler

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import java.io.Closeable
import java.io.File

/** Executes trusted project code only. Build on a worker, render on the main thread. */
class XmlPreviewEngine(
    private val resources: ResourceApkBuilder,
    private val platforms: AndroidJarProvider,
    private val bytecode: PreviewBytecodeBuilder = PreviewBytecodeBuilder(),
    private val resourceLoader: PreviewResourceLoader = PreviewResourceLoader(),
    private val inflater: PreviewLayoutInflater = PreviewLayoutInflater()
) {
    data class Request(
        val resources: ResourceApkBuilder.Request,
        val sourceDirectories: List<File> = emptyList(),
        val kotlinLibraries: List<File> = emptyList(),
        val hostClasspath: List<File> = emptyList()
    )

    class Build internal constructor(
        internal val resources: ResourceApkBuilder.Result,
        internal val bytecode: PreviewBytecodeBuilder.Result,
        internal val nativeDirectory: File?
    ) : Closeable {
        val diagnostics get() = bytecode.diagnostics
        internal var closed = false
            private set
        override fun close() {
            if (closed) return
            closed = true
            bytecode.directory.deleteRecursively()
            resources.directory.deleteRecursively()
        }
    }

    class Rendered internal constructor(
        val view: View,
        private val session: PreviewResourceLoader.Session
    ) : Closeable {
        private var closed = false
        override fun close() {
            check(Looper.myLooper() == Looper.getMainLooper())
            if (closed) return
            closed = true
            (view.parent as? ViewGroup)?.removeView(view)
            session.close()
        }
    }

    fun build(request: Request, workspace: File): Build {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Build requires a worker thread" }
        val platform = platforms.requirePlatform(request.resources.compileSdk)
        val hasKotlin = request.sourceDirectories.any { root ->
            root.walkTopDown().any { it.isFile && it.extension == "kt" }
        }
        val resourceRequest = request.resources.copy(
            includeKotlinStdlib = request.resources.includeKotlinStdlib ||
                (hasKotlin && request.kotlinLibraries.isEmpty())
        )
        val compiled = resources.build(resourceRequest, workspace)
        try {
            val nativeDirectory = PreviewNativeLibraries().prepare(compiled.nativeLibraries, File(compiled.directory, "jni"))
            val dex = bytecode.build(
                PreviewBytecodeBuilder.Request(
                    request.sourceDirectories, compiled, platform,
                    request.kotlinLibraries, request.hostClasspath, request.resources.minSdk
                ), workspace
            )
            return Build(compiled, dex, nativeDirectory)
        } catch (failure: Throwable) {
            compiled.directory.deleteRecursively()
            throw failure
        }
    }

    /** Keep the build alive until every rendered session has been closed. */
    fun render(
        context: Context,
        build: Build,
        packageName: String,
        layoutName: String,
        themeName: String? = null,
        parent: ViewGroup? = null
    ): Rendered {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Render requires the UI thread" }
        check(!build.closed) { "Preview build is closed" }
        require(packageName.isNotBlank())
        val session = resourceLoader.open(context, build.resources.resourceApk)
        try {
            val loader = PreviewClassLoader(context.classLoader).create(
                build.bytecode.dexFiles, File(build.bytecode.directory, "optimized"), build.nativeDirectory
            )
            val declaredTheme = themeName ?: PreviewThemeResolver.declaredTheme(
                File(build.resources.directory, "AndroidManifest.xml"), layoutName
            )
            val theme = PreviewThemeResolver.resolve(session.resources, packageName, declaredTheme)
            val previewContext = PreviewContext(context, session.resources, loader, packageName, theme)
            return Rendered(inflater.inflate(previewContext, layoutName, parent), session)
        } catch (failure: Throwable) {
            session.close()
            throw failure
        }
    }
}
