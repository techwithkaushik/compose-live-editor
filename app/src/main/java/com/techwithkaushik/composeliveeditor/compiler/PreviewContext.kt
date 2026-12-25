package com.techwithkaushik.composeliveeditor.compiler

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Resources
import android.view.LayoutInflater

class PreviewContext(
    base: Context,
    private val previewResources: Resources,
    private val previewLoader: ClassLoader,
    private val previewPackage: String,
    themeId: Int = android.R.style.Theme_Material_Light_NoActionBar
) : ContextWrapper(base) {
    private val previewTheme = previewResources.newTheme().apply {
        if (themeId != 0) applyStyle(themeId, true)
    }
    private val inflater by lazy {
        // Start from the application inflater to avoid inheriting the host Activity factory.
        LayoutInflater.from(baseContext.applicationContext).cloneInContext(this).apply {
            check(factory == null && factory2 == null) { "Host inflater already has a factory" }
            factory2 = PreviewWidgetFactory(this@PreviewContext)
        }
    }

    override fun getResources(): Resources = previewResources
    override fun getAssets(): AssetManager = previewResources.assets
    override fun getClassLoader(): ClassLoader = previewLoader
    override fun getPackageName(): String = previewPackage
    override fun getTheme(): Resources.Theme = previewTheme
    override fun setTheme(resid: Int) { previewTheme.applyStyle(resid, true) }
    override fun getSystemService(name: String): Any? =
        if (name == Context.LAYOUT_INFLATER_SERVICE) inflater else super.getSystemService(name)
}
