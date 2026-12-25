package com.techwithkaushik.composeliveeditor.compiler

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File

class PreviewResourceLoader {
    class Session(val resources: Resources, private val release: () -> Unit) : Closeable {
        override fun close() = release()
    }

    @Suppress("DEPRECATION")
    fun open(context: Context, apk: File): Session {
        require(apk.isFile && apk.length() > 0)
        val base = context.resources
        if (Build.VERSION.SDK_INT >= 30) {
            return Modern.open(context, apk)
        }
        val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
        try {
            val add = AssetManager::class.java.getMethod("addAssetPath", String::class.java)
            val cookie = add.invoke(assets, apk.absolutePath) as Int
            check(cookie != 0) { "Android rejected preview resource APK" }
            val resources = Resources(assets, base.displayMetrics, base.configuration)
            return Session(resources) { assets.close() }
        } catch (failure: Throwable) {
            assets.close()
            throw failure
        }
    }

    @android.annotation.TargetApi(30)
    private object Modern {
        fun open(context: Context, apk: File): Session {
            val isolated = context.createConfigurationContext(context.resources.configuration)
            val resources = isolated.resources
            val provider = ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY).use {
                ResourcesProvider.loadFromApk(it)
            }
            val loader = ResourcesLoader()
            try {
                loader.addProvider(provider)
                resources.addLoaders(loader)
                return Session(resources) {
                    resources.removeLoaders(loader)
                    loader.removeProvider(provider)
                    provider.close()
                }
            } catch (failure: Throwable) {
                loader.removeProvider(provider)
                provider.close()
                throw failure
            }
        }
    }
}
