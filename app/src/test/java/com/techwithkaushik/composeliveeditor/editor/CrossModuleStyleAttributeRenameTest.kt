package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CrossModuleStyleAttributeRenameTest {
    private fun put(root: File, path: String, content: String): File = File(root,path).apply {
        parentFile.mkdirs()
        writeText(content)
    }
    private fun fixture(block: (File) -> Unit) {
        val root = Files.createTempDirectory("style-attribute-rename").toFile()
        try {
            put(root,"settings.gradle.kts","include(\":app\", \":first\", \":second\")")
            put(root,"app/build.gradle.kts","android { namespace = \"example.app\" }\ndependencies { implementation(project(\":first\")); implementation(project(\":second\")) }")
            for (module in listOf("app","first","second")) {
                put(root,"$module/src/main/AndroidManifest.xml","<manifest/>")
                if (module != "app") put(root,"$module/build.gradle.kts","android { namespace = \"example.$module\" }")
            }
            block(root)
        } finally { root.deleteRecursively() }
    }
    private fun plan(root: File, active: File, reference: String, replacement: String): XmlResourceRename.Plan {
        val text = active.readText()
        val cursor = text.indexOf(reference)
        check(cursor >= 0)
        return XmlResourceRename.plan(root,text,cursor+2,active,replacement)
    }

    @Test fun qualifiedAttributeAndGeneratedFieldsRespectModuleOwnership() = fixture { root ->
        val first = put(root,"first/src/main/res/values/attrs.xml","""
            <resources>
                <attr name="title" format="string"/>
                <declare-styleable name="Widget"><attr name="title"/><attr name="android:title"/></declare-styleable>
            </resources>
        """.trimIndent())
        val second = put(root,"second/src/main/res/values/attrs.xml",first.readText())
        val active = put(root,"app/src/main/res/layout/screen.xml","""
            <View xmlns:a="http://schemas.android.com/apk/res/example.first"
                xmlns:b="http://schemas.android.com/apk/res/example.second"
                xmlns:android="http://schemas.android.com/apk/res/android"
                a:title="?example.first:title" b:title="?example.second:attr/title" android:title="?android:attr/title"/>
        """.trimIndent())
        val styles = put(root,"app/src/main/res/values/styles.xml","<resources><style name=\"Theme\"><item name=\"example.first:title\">A</item><item name=\"example.second:title\">B</item></style></resources>")
        val code = put(root,"app/src/main/java/Ids.kt","""
            package example.app
            import example.first.R as FirstR
            import example.second.R as SecondR
            val a = FirstR.attr.title
            val b = FirstR.styleable.Widget_title
            val c = SecondR.attr.title
            val d = SecondR.styleable.Widget_title
            val e = FirstR.styleable.Widget_android_title
        """.trimIndent())
        val original = second.readText()
        XmlResourceRename.apply(plan(root,active,"?example.first:title","heading"))
        assertTrue(first.readText().contains("<attr name=\"heading\" format=\"string\"/>"))
        assertTrue(first.readText().contains("<attr name=\"heading\"/>"))
        assertTrue(first.readText().contains("android:title"))
        assertEquals(original,second.readText())
        assertTrue(active.readText().contains("a:heading=\"?example.first:heading\""))
        assertTrue(active.readText().contains("b:title=\"?example.second:attr/title\""))
        assertTrue(active.readText().contains("android:title=\"?android:attr/title\""))
        assertTrue(styles.readText().contains("name=\"example.first:heading\""))
        assertTrue(styles.readText().contains("name=\"example.second:title\""))
        assertTrue(code.readText().contains("FirstR.attr.heading"))
        assertTrue(code.readText().contains("FirstR.styleable.Widget_heading"))
        assertTrue(code.readText().contains("SecondR.styleable.Widget_title"))
        assertTrue(code.readText().contains("FirstR.styleable.Widget_android_title"))
    }

    @Test fun dependentStyleableMemberIsReferenceNotSecondAttributeOwner() = fixture { root ->
        val declaration = put(root,"first/src/main/res/values/attrs.xml","<resources><attr name=\"title\" format=\"string\"/></resources>")
        val active = put(root,"app/src/main/res/layout/screen.xml","<View xmlns:app=\"http://schemas.android.com/apk/res-auto\" app:title=\"?attr/title\"/>")
        val group = put(root,"app/src/main/res/values/attrs.xml","<resources><declare-styleable name=\"ConsumerWidget\"><attr name=\"title\"/></declare-styleable></resources>")
        val code = put(root,"app/src/main/java/Ids.kt","package example.app\nval slot = R.styleable.ConsumerWidget_title")
        XmlResourceRename.apply(plan(root,active,"?attr/title","heading"))
        assertTrue(declaration.readText().contains("name=\"heading\""))
        assertTrue(group.readText().contains("<attr name=\"heading\"/>"))
        assertTrue(active.readText().contains("app:heading=\"?attr/heading\""))
        assertTrue(code.readText().contains("R.styleable.ConsumerWidget_heading"))
    }

    @Test fun ambiguousResAutoAttributeCancelsRename() = fixture { root ->
        for (module in listOf("first","second"))
            put(root,"$module/src/main/res/values/attrs.xml","<resources><attr name=\"title\" format=\"string\"/></resources>")
        val active = put(root,"app/src/main/res/layout/screen.xml","<View xmlns:app=\"http://schemas.android.com/apk/res-auto\" app:title=\"?example.first:attr/title\"/>")
        assertTrue(runCatching { plan(root,active,"?example.first:attr/title","heading") }.isFailure)
    }

    @Test fun styleParentsAndGeneratedStyleFieldsRespectNamespaces() = fixture { root ->
        val first = put(root,"first/src/main/res/values/styles.xml","<resources><style name=\"Theme.Base\" parent=\"\"/></resources>")
        val second = put(root,"second/src/main/res/values/styles.xml",first.readText())
        val active = put(root,"app/src/main/res/layout/screen.xml","<View style=\"@example.first:style/Theme.Base\"/>")
        val parents = put(root,"app/src/main/res/values/styles.xml","<resources><style name=\"Child\" parent=\"example.first:style/Theme.Base\"/><style name=\"Other\" parent=\"example.second:style/Theme.Base\"/></resources>")
        val code = put(root,"app/src/main/java/Ids.kt","""
            package example.app
            import example.first.R as FirstR
            import example.second.R as SecondR
            val a = FirstR.style.Theme_Base
            val b = SecondR.style.Theme_Base
        """.trimIndent())
        val original = second.readText()
        XmlResourceRename.apply(plan(root,active,"@example.first:style/Theme.Base","Theme.Updated"))
        assertTrue(first.readText().contains("name=\"Theme.Updated\""))
        assertTrue(parents.readText().contains("parent=\"example.first:style/Theme.Updated\""))
        assertTrue(parents.readText().contains("parent=\"example.second:style/Theme.Base\""))
        assertTrue(code.readText().contains("FirstR.style.Theme_Updated"))
        assertTrue(code.readText().contains("SecondR.style.Theme_Base"))
        assertEquals(original,second.readText())
    }

    @Test fun implicitChildInConsumerRequiresManualReview() = fixture { root ->
        put(root,"first/src/main/res/values/styles.xml","<resources><style name=\"Theme.Base\" parent=\"\"/></resources>")
        val active = put(root,"app/src/main/res/layout/screen.xml","<View style=\"@example.first:style/Theme.Base\"/>")
        put(root,"app/src/main/res/values/styles.xml","<resources><style name=\"Theme.Base.Child\"/></resources>")
        assertTrue(runCatching { plan(root,active,"@example.first:style/Theme.Base","Theme.Updated") }.isFailure)
    }

    @Test fun generatedStyleableDestinationCollisionCancelsRename() = fixture { root ->
        put(root,"first/src/main/res/values/attrs.xml","<resources><attr name=\"title\" format=\"string\"/><declare-styleable name=\"Widget\"><attr name=\"title\"/></declare-styleable><declare-styleable name=\"Widget_heading\"/></resources>")
        val active = put(root,"app/src/main/res/layout/screen.xml","<View value=\"?example.first:attr/title\"/>")
        assertTrue(runCatching { plan(root,active,"?example.first:attr/title","heading") }.isFailure)
    }
}
