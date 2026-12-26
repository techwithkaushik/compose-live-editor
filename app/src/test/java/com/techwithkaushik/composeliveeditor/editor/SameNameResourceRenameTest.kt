package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class SameNameResourceRenameTest {
    private fun put(root: File, path: String, content: String): File = File(root,path).apply {
        parentFile.mkdirs()
        writeText(content)
    }

    private fun fixture(block: (File) -> Unit) {
        val root = Files.createTempDirectory("same-name-resource-rename").toFile()
        try {
            put(root,"settings.gradle.kts","include(\":app\", \":first\", \":second\")")
            put(root,"app/build.gradle.kts","android { namespace = \"example.app\" }\ndependencies { implementation(project(\":first\")); implementation(project(\":second\")) }")
            for (module in listOf("app","first","second")) {
                put(root,"$module/src/main/AndroidManifest.xml","<manifest/>")
                if (module != "app") {
                    put(root,"$module/build.gradle.kts","android { namespace = \"example.$module\" }")
                    put(root,"$module/src/main/res/values/strings.xml","<resources><string name=\"title\">$module</string></resources>")
                }
            }
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun plan(root: File, active: File, reference: String, replacement: String = "heading"): XmlResourceRename.Plan {
        val source = active.readText()
        val start = source.indexOf(reference)
        check(start >= 0)
        return XmlResourceRename.plan(root,source,start+2,active,replacement)
    }

    @Test fun qualifiedSelectionRenamesOnlySelectedDeclarationsAndReferences() = fixture { root ->
        val active = put(root,"app/src/main/res/layout/view.xml","<View a=\"@example.first:string/title\" b=\"@example.second:string/title\"/>")
        val firstXml = put(root,"first/src/main/res/layout/view.xml","<View a=\"@string/title\"/>")
        val otherXml = put(root,"second/src/main/res/layout/view.xml","<View a=\"@string/title\"/>")
        val code = put(root,"app/src/main/java/View.kt","""
            package example.app
            import example.first.R as FirstR
            import example.second.R as SecondR
            val first = FirstR.string.title
            val second = SecondR.string.title
        """.trimIndent())
        val java = put(root,"app/src/main/java/ViewIds.java","""
            package example.app;
            class ViewIds {
                int first = example.first.R.string.title;
                int second = example.second.R.string.title;
            }
        """.trimIndent())
        val firstDeclaration = File(root,"first/src/main/res/values/strings.xml")
        val otherDeclaration = File(root,"second/src/main/res/values/strings.xml")
        val originalOtherDeclaration = otherDeclaration.readText()
        val originalOtherXml = otherXml.readText()
        val result = plan(root,active,"@example.first:string/title")
        assertTrue(result.changes.none { it.file == otherDeclaration || it.file == otherXml })
        XmlResourceRename.apply(result)
        assertTrue(active.readText().contains("@example.first:string/heading"))
        assertTrue(active.readText().contains("@example.second:string/title"))
        assertTrue(firstDeclaration.readText().contains("name=\"heading\""))
        assertTrue(firstXml.readText().contains("@string/heading"))
        assertTrue(code.readText().contains("FirstR.string.heading"))
        assertTrue(code.readText().contains("SecondR.string.title"))
        assertTrue(java.readText().contains("example.first.R.string.heading"))
        assertTrue(java.readText().contains("example.second.R.string.title"))
        assertEquals(originalOtherDeclaration,otherDeclaration.readText())
        assertEquals(originalOtherXml,otherXml.readText())
    }

    @Test fun unqualifiedReferenceInSeparateModuleCanSelectItsOwnResource() = fixture { root ->
        val active = put(root,"first/src/main/res/layout/view.xml","<View a=\"@string/title\"/>")
        val other = put(root,"second/src/main/java/View.kt","package example.second\nval text = R.string.title")
        val result = plan(root,active,"@string/title")
        assertTrue(result.changes.any { it.file == active && it.after.contains("@string/heading") })
        assertTrue(result.changes.none { it.file == other })
    }

    @Test fun ambiguousUnqualifiedConsumerReferenceCancelsWholeRename() = fixture { root ->
        val active = put(root,"app/src/main/res/layout/view.xml","<View a=\"@example.first:string/title\" b=\"@string/title\"/>")
        val original = active.readText()
        assertTrue(runCatching { plan(root,active,"@example.first:string/title") }.isFailure)
        assertEquals(original,active.readText())
        assertTrue(File(root,"first/src/main/res/values/strings.xml").readText().contains("name=\"title\""))
    }

    @Test fun transitiveRReferenceWithTwoOwnersCancelsRename() = fixture { root ->
        val active = put(root,"app/src/main/res/layout/view.xml","<View a=\"@example.first:string/title\"/>")
        put(root,"gradle.properties","android.nonTransitiveRClass=false")
        put(root,"app/src/main/java/View.kt","package example.app\nval text = R.string.title")
        assertTrue(runCatching { plan(root,active,"@example.first:string/title") }.isFailure)
    }

    @Test fun duplicateFileResourcesMoveOnlySelectedOwner() = fixture { root ->
        val active = put(root,"app/src/main/res/layout/view.xml","<View a=\"@example.first:layout/panel\" b=\"@example.second:layout/panel\"/>")
        val first = put(root,"first/src/main/res/layout/panel.xml","<View/>")
        val firstLandscape = put(root,"first/src/main/res/layout-land/panel.xml","<View/>")
        val other = put(root,"second/src/main/res/layout/panel.xml","<View/>")
        val result = plan(root,active,"@example.first:layout/panel","screen")
        assertEquals(setOf(first,firstLandscape),result.moves.map { it.from }.toSet())
        XmlResourceRename.apply(result)
        assertFalse(first.exists())
        assertFalse(firstLandscape.exists())
        assertTrue(File(first.parentFile,"screen.xml").exists())
        assertTrue(File(firstLandscape.parentFile,"screen.xml").exists())
        assertTrue(other.exists())
        assertTrue(active.readText().contains("@example.second:layout/panel"))
    }

    @Test fun destinationCollisionInSharedConsumerStillCancels() = fixture { root ->
        val active = put(root,"app/src/main/res/layout/view.xml","<View a=\"@example.first:string/title\"/>")
        put(root,"second/src/main/res/values/other.xml","<resources><string name=\"heading\">Other</string></resources>")
        assertTrue(runCatching { plan(root,active,"@example.first:string/title") }.isFailure)
    }
}
