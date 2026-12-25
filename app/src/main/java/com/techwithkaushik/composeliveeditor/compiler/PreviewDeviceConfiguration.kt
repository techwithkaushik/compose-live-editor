package com.techwithkaushik.composeliveeditor.compiler

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

data class PreviewDeviceConfiguration(
    val widthDp: Int = 360,
    val heightDp: Int = 640,
    val densityDpi: Int = 160,
    val fontScale: Float = 1f,
    val locale: String = "",
    val night: String = "system"
) {
    init {
        require(widthDp in 120..2000 && heightDp in 120..3000)
        require(densityDpi in 80..640)
        require(fontScale in 0.5f..2f)
        require(night in setOf("system", "light", "dark"))
    }

    fun apply(context: Context): Context {
        val config = Configuration(context.resources.configuration)
        config.screenWidthDp = widthDp
        config.screenHeightDp = heightDp
        config.smallestScreenWidthDp = minOf(widthDp, heightDp)
        config.orientation = if (widthDp > heightDp) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        config.densityDpi = densityDpi
        config.fontScale = fontScale
        if (locale.isNotBlank()) {
            val selected = Locale.forLanguageTag(locale)
            require(selected.language.isNotBlank()) { "Invalid locale" }
            config.setLocales(LocaleList(selected))
            config.setLayoutDirection(selected)
        }
        if (night != "system") {
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (night == "dark") Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
        return context.createConfigurationContext(config)
    }
}
