package com.techwithkaushik.composeliveeditor.compiler

import android.content.res.Resources
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

object PreviewThemeResolver {
    private const val ANDROID = "http://schemas.android.com/apk/res/android"

    fun declaredTheme(manifest: File, layoutName: String): String? {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val root = factory.newDocumentBuilder().parse(manifest).documentElement
        val app = root.getElementsByTagName("application").item(0) as? Element ?: return null
        val activityName = layoutName.removePrefix("activity_").split('_')
            .joinToString("") { it.replaceFirstChar { ch -> ch.uppercaseChar() } } + "Activity"
        val activities = app.getElementsByTagName("activity")
        if (layoutName.startsWith("activity_")) {
            for (i in 0 until activities.length) {
                val activity = activities.item(i) as? Element ?: continue
                if (activity.getAttributeNS(ANDROID, "name").substringAfterLast('.') == activityName) {
                    activity.getAttributeNS(ANDROID, "theme").takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        }
        return app.getAttributeNS(ANDROID, "theme").takeIf { it.isNotBlank() }
    }

    fun resolve(resources: Resources, packageName: String, reference: String?): Int {
        if (reference.isNullOrBlank()) return android.R.style.Theme_Material_Light_NoActionBar
        val value = reference.trim().removePrefix("@").removePrefix("+")
        val pkg = value.substringBefore(':', packageName)
        val name = value.substringAfter(':').removePrefix("style/")
        val id = resources.getIdentifier(name, "style", pkg)
        require(id != 0) { "Theme not found: $reference" }
        return id
    }
}
