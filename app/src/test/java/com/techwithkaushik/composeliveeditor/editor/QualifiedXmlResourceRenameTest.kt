package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class QualifiedXmlResourceRenameTest {
    private fun fixture(block: (File, File, File) -> Unit) {
        val root = Files.createTempDirectory("qualified-xml-rename").toFile()
        try {
            fun put(path: String, value: String): File = File(root,path).apply {
                parentFile.mkdirs()
                writeText(value)
            }
            put("settings.gradle.kts","include(\":app\", \":lib\")")
            put("app/build.gradle.kts","android { namespace = \"example.app\" }\ndependencies { implementation(project(\":lib\")) }")
            put("lib/build.gradle.kts","android { namespace = \"example.lib\" }")
            put("lib/src/main/AndroidManifest.xml","<manifest/>")
            put("app/src/main/AndroidManifest.xml","<manifest/>")
            val declaration = put("lib/src/main/res/values/strings.xml","<resources><string name=\"title\">Title</string></resources>")
            val active = put("app/src/main/res/layout/screen.xml", """
                <View text="@example.lib:string/title" other="@string/title" framework="@android:string/title">
                    <!-- @example.lib:string/title -->
                    <![CDATA[@example.lib:string/title]]>
                    <Text value="\@example.lib:string/title"/>
                    <Text value="@*example.lib:string/title"/>
                </View>
            """.trimIndent())
            block(root,active,declaration)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun plan(root: File, active: File, reference: String): XmlResourceRename.Plan {
        val source = active.readText()
        val start = source.indexOf(reference)
        check(start >= 0)
        return XmlResourceRename.plan(root,source,start+2,active,"heading")
    }

    @Test fun renameFromQualifiedReferenceAndPreserveLiteralText() = fixture { root, active, declaration ->
        val planned = plan(root,active,"@example.lib:string/title")
        val changed = planned.changes.single { it.file == active }.after
        assertTrue(changed.contains("text=\"@example.lib:string/heading\""))
        assertTrue(changed.contains("other=\"@string/heading\""))
        assertTrue(changed.contains("framework=\"@android:string/title\""))
        assertTrue(changed.contains("<!-- @example.lib:string/title -->"))
        assertTrue(changed.contains("<![CDATA[@example.lib:string/title]]>"))
        assertTrue(changed.contains("\\@example.lib:string/title"))
        assertTrue(changed.contains("@*example.lib:string/heading"))
        assertTrue(planned.changes.single { it.file == declaration }.after.contains("name=\"heading\""))
        XmlResourceRename.apply(planned)
        assertEquals(changed,active.readText())
    }

    @Test fun renameFromUnqualifiedReferenceAlsoUpdatesQualifiedReferences() = fixture { root, active, _ ->
        val planned = plan(root,active,"@string/title")
        assertTrue(planned.changes.single { it.file == active }.after.contains("@example.lib:string/heading"))
    }

    @Test fun rejectFrameworkAndUnknownNamespaceWithoutWriting() = fixture { root, active, declaration ->
        val before = active.readText()
        assertTrue(runCatching { plan(root,active,"@android:string/title") }.isFailure)
        active.writeText(before.replace("other=\"@string/title\"","other=\"@external.lib:string/title\""))
        assertTrue(runCatching { plan(root,active,"@example.lib:string/title") }.isFailure)
        assertTrue(declaration.readText().contains("name=\"title\""))
    }

    @Test fun rejectQualifiedReferenceFromNonConsumer() = fixture { root, active, _ ->
        File(root,"app/build.gradle.kts").writeText("android { namespace = \"example.app\" }")
        assertTrue(runCatching { plan(root,active,"@example.lib:string/title") }.isFailure)
    }

    @Test fun singleModuleQualifiedSelection() = fixture { root, active, declaration ->
        // Move the XML into the library and remove the second module.
        val target = File(root,"lib/src/main/res/layout/screen.xml")
        target.parentFile.mkdirs()
        active.copyTo(target)
        File(root,"app").deleteRecursively()
        File(root,"settings.gradle.kts").writeText("include(\":lib\")")
        val planned = plan(root,target,"@example.lib:string/title")
        assertTrue(planned.changes.single { it.file == target }.after.contains("@example.lib:string/heading"))
        assertTrue(planned.changes.single { it.file == declaration }.after.contains("name=\"heading\""))
    }
}
