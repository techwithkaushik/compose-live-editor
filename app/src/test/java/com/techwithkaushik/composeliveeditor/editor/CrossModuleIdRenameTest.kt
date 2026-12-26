package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CrossModuleIdRenameTest {
    private fun put(root: File, path: String, value: String): File = File(root,path).apply {
        parentFile.mkdirs()
        writeText(value)
    }

    private fun fixture(block: (File) -> Unit) {
        val root = Files.createTempDirectory("cross-module-id-rename").toFile()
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

    private fun plan(root: File, file: File, reference: String): XmlResourceRename.Plan {
        val source = file.readText()
        val cursor = source.indexOf(reference)
        check(cursor >= 0)
        return XmlResourceRename.plan(root,source,cursor+2,file,"heading")
    }

    @Test fun renameGeneratedIdAndExplicitDeclarationsInOnlyOneModule() = fixture { root ->
        val selected = put(root,"first/src/main/res/layout/view.xml","<View id=\"@+id/title\" next=\"@id/title\"/>")
        val landscape = put(root,"first/src/main/res/layout-land/view.xml","<View id=\"@+id/title\"/>")
        val values = put(root,"first/src/main/res/values/ids.xml","<resources><item type=\"id\" name=\"title\"/><public type=\"id\" name=\"title\"/></resources>")
        val other = put(root,"second/src/main/res/layout/view.xml","<View id=\"@+id/title\" next=\"@id/title\"/>")
        val consumer = put(root,"app/src/main/res/layout/screen.xml","<View a=\"@example.first:id/title\" b=\"@example.second:id/title\"/>")
        val code = put(root,"app/src/main/java/Ids.kt","""
            package example.app
            import example.first.R as FirstR
            import example.second.R as SecondR
            val a = FirstR.id.title
            val b = SecondR.id.title
        """.trimIndent())
        val unchanged = other.readText()
        val result = plan(root,selected,"@+id/title")
        XmlResourceRename.apply(result)
        assertTrue(selected.readText().contains("@+id/heading"))
        assertTrue(selected.readText().contains("@id/heading"))
        assertTrue(landscape.readText().contains("@+id/heading"))
        assertTrue(values.readText().contains("<item type=\"id\" name=\"heading\"/>"))
        assertTrue(values.readText().contains("<public type=\"id\" name=\"heading\"/>"))
        assertTrue(consumer.readText().contains("@example.first:id/heading"))
        assertTrue(consumer.readText().contains("@example.second:id/title"))
        assertTrue(code.readText().contains("FirstR.id.heading"))
        assertTrue(code.readText().contains("SecondR.id.title"))
        assertEquals(unchanged,other.readText())
    }

    @Test fun qualifiedSelectionFindsOwningIdAndIgnoresEscapedDeclarations() = fixture { root ->
        val owner = put(root,"first/src/main/res/layout/view.xml","<View id=\"@+id/title\"/>")
        val other = put(root,"second/src/main/res/layout/view.xml","""
            <View text="\@+id/title">
                <!-- @+id/title -->
                <![CDATA[@+id/title]]>
            </View>
        """.trimIndent())
        val consumer = put(root,"app/src/main/res/layout/screen.xml","<View a=\"@example.first:id/title\" b=\"@id/title\"/>")
        val result = plan(root,consumer,"@example.first:id/title")
        assertTrue(result.changes.any { it.file == owner && it.after.contains("@+id/heading") })
        assertTrue(result.changes.any { it.file == consumer && it.after.contains("@id/heading") })
        assertTrue(result.changes.none { it.file == other })
    }

    @Test fun ambiguousUnqualifiedIdConsumerPreventsPartialRename() = fixture { root ->
        val owner = put(root,"first/src/main/res/layout/view.xml","<View id=\"@+id/title\"/>")
        put(root,"second/src/main/res/layout/view.xml","<View id=\"@+id/title\"/>")
        put(root,"app/src/main/res/layout/screen.xml","<View id=\"@id/title\"/>")
        assertTrue(runCatching { plan(root,owner,"@+id/title") }.isFailure)
        assertTrue(owner.readText().contains("@+id/title"))
    }

    @Test fun declarationInDependentModuleIsNotMistakenForReferenceToLibrary() = fixture { root ->
        put(root,"first/src/main/res/layout/view.xml","<View id=\"@+id/title\"/>")
        val active = put(root,"app/src/main/res/layout/screen.xml","<View id=\"@+id/title\"/>")
        val result = plan(root,active,"@+id/title")
        assertEquals(setOf(active),result.changes.map { it.file }.toSet())
        assertTrue(result.changes.single().after.contains("@+id/heading"))
    }
}
