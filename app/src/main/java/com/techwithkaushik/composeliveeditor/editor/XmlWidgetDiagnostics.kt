package com.techwithkaushik.composeliveeditor.editor

import android.content.res.Resources
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.Locator
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

object XmlWidgetDiagnostics {
    private const val ANDROID = "http://schemas.android.com/apk/res/android"
    private val special = setOf("layout", "data", "variable", "import", "merge", "include", "fragment", "view", "requestFocus", "tag")
    private val enums = mapOf(
        "orientation" to setOf("horizontal", "vertical"),
        "visibility" to setOf("visible", "invisible", "gone"),
        "scaleType" to setOf("matrix", "fitXY", "fitStart", "fitCenter", "fitEnd", "center", "centerCrop", "centerInside")
    )
    private val booleans = setOf("enabled", "clickable", "focusable", "checked", "selected", "longClickable", "focusableInTouchMode")
    private val dimension = Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:dp|dip|sp|px|pt|in|mm)""")
    fun analyze(source: String, catalog: Array<String>): List<EditorDiagnostic> {
        val result = mutableListOf<EditorDiagnostic>()
        val known = catalog.toHashSet()
        try {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            val handler = object : DefaultHandler() {
                private var locator: Locator? = null
                override fun setDocumentLocator(value: Locator) { locator = value }
                private fun warn(message: String, rule: String) {
                    if (result.size < 200) result.add(EditorDiagnostic(message,
                        (locator?.lineNumber ?: 1).coerceAtLeast(1), 1, DiagnosticSeverity.WARNING, rule))
                }
                override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
                    val name = if (qName.isNotEmpty()) qName else localName
                    val widget = if (name == "view") attrs.getValue("class") ?: "" else name
                    if (known.isNotEmpty() && widget.isNotEmpty() && widget !in special &&
                        widget !in known && "android.widget.$widget" !in known && "android.view.$widget" !in known) {
                        warn("Widget not found in current index: $widget", "xml-widget")
                    }
                    for (i in 0 until attrs.length) {
                        if (attrs.getURI(i) != ANDROID) continue
                        val attr = attrs.getLocalName(i)
                        val value = attrs.getValue(i)
                        if (value.startsWith("@") || value.startsWith("?")) continue
                        val valid = when {
                            attr in enums -> value in enums.getValue(attr) || value.toIntOrNull() != null
                            attr in booleans -> value in setOf("true", "false", "0", "1")
                            attr in setOf("layout_width", "layout_height") -> value in setOf("match_parent", "fill_parent", "wrap_content") || dimension.matches(value)
                            else -> true
                        }
                        if (!valid) warn("Unexpected value for android:$attr: $value", "xml-attribute:$attr")
                    }
                }
            }
            factory.newSAXParser().parse(InputSource(StringReader(source)), handler)
        } catch (_: Exception) { return emptyList() }
        return result
    }
}
