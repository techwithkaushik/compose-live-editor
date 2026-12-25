package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

object XmlCompletionCatalog {
    fun keywords(workspace: File?): Array<String> {
        val result = linkedSetOf(
            "LinearLayout", "RelativeLayout", "FrameLayout", "GridLayout", "TableLayout",
            "ScrollView", "HorizontalScrollView", "TextView", "EditText", "Button",
            "ImageView", "ImageButton", "CheckBox", "RadioButton", "RadioGroup",
            "Switch", "ProgressBar", "SeekBar", "Spinner", "ListView", "View", "ViewStub",
            "include", "merge", "fragment", "androidx.constraintlayout.widget.ConstraintLayout",
            "androidx.recyclerview.widget.RecyclerView", "androidx.cardview.widget.CardView",
            "androidx.coordinatorlayout.widget.CoordinatorLayout",
            "com.google.android.material.button.MaterialButton",
            "com.google.android.material.textfield.TextInputLayout",
            "com.google.android.material.textfield.TextInputEditText",
            "com.google.android.material.card.MaterialCardView",
            "com.google.android.material.appbar.MaterialToolbar",
            "match_parent", "wrap_content", "vertical", "horizontal", "visible", "invisible", "gone",
            "xmlns:android", "xmlns:app", "xmlns:tools"
        )
        listOf("id","layout_width","layout_height","layout_weight","layout_gravity","gravity",
            "orientation","padding","paddingStart","paddingEnd","paddingTop","paddingBottom",
            "layout_margin","layout_marginStart","layout_marginEnd","layout_marginTop","layout_marginBottom",
            "text","textColor","textSize","textStyle","hint","inputType","background","src","visibility",
            "enabled","clickable","contentDescription","minWidth","minHeight","theme","alpha"
        ).forEach { result.add("android:$it"); result.add(it) }
        if (workspace == null || !workspace.isDirectory) return result.toTypedArray()
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        workspace.walkTopDown().maxDepth(16).onEnter { it.name !in setOf(".git",".gradle","build",".idea") }
            .filter { it.isFile && it.length() <= 1024 * 1024 }.take(12000).forEach { file ->
                val folder = file.parentFile ?: return@forEach
                val type = folder.name.substringBefore('-')
                if (folder.parentFile?.name == "res") {
                    if (type != "values") {
                        result.add("@$type/"+file.nameWithoutExtension.removeSuffix(".9"))
                        result.add(file.nameWithoutExtension.removeSuffix(".9"))
                    } else if (file.extension == "xml") {
                        runCatching {
                            val nodes = factory.newDocumentBuilder().parse(file).documentElement.childNodes
                            for (i in 0 until nodes.length) {
                                val node = nodes.item(i) as? org.w3c.dom.Element ?: continue
                                val name = node.getAttribute("name")
                                val kind = if (node.tagName == "item") node.getAttribute("type") else node.tagName
                                if (name.isNotBlank() && kind.isNotBlank()) {
                                    result.add("@$kind/$name"); result.add(name)
                                    if (kind == "attr") { result.add("app:$name"); result.add("?attr/$name") }
                                }
                            }
                        }
                    }
                    if (type == "layout" && file.extension == "xml") {
                        Regex("""@\+id/([A-Za-z_][A-Za-z0-9_]*)""").findAll(file.readText()).forEach {
                            result.add("@id/"+it.groupValues[1]); result.add(it.groupValues[1])
                        }
                    }
                } else if (file.extension in setOf("java","kt")) {
                    val source = file.readText()
                    val pkg = Regex("""\bpackage\s+([A-Za-z0-9_.]+)""").find(source)?.groupValues?.get(1)
                    Regex("""\bclass\s+([A-Za-z_][A-Za-z0-9_]*)[^{\n]*(?:View|Layout|Button|TextView|EditText)\b""")
                        .findAll(source).forEach { if (pkg != null) result.add("$pkg."+it.groupValues[1]) }
                }
            }
        return result.toTypedArray()
    }
}
