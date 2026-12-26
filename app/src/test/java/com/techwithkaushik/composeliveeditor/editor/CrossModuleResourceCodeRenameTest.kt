package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CrossModuleResourceCodeRenameTest {
    @Test fun importedAliasedAndQualifiedReferences() {
        val source = """
            package example.app
            import example.lib.R as LibraryR
            import android.R
            import example.lib.R.string.title as label
            val a = LibraryR.string.title
            val b = example.lib.R.string.title
            val c = R.string.title
            val d = label
            // LibraryR.string.title
            val e = "LibraryR.string.title"
        """.trimIndent()
        val actual = ResourceCodeRename.rewriteScoped(source,"string","title","heading") { it == "example.lib" }
        assertEquals(source
            .replace("import example.lib.R.string.title as label","import example.lib.R.string.heading as label")
            .replace("val a = LibraryR.string.title","val a = LibraryR.string.heading")
            .replace("val b = example.lib.R.string.title","val b = example.lib.R.string.heading"),actual)
    }

    @Test fun rejectsBareStaticImportAndShadowedAlias() {
        val examples = listOf(
            "import static example.lib.R.string.title;\nclass A { int x = title; }",
            "import example.lib.R as LibR\nfun f(LibR: Any) = LibR.string.title"
        )
        for (source in examples) {
            assertTrue(runCatching {
                ResourceCodeRename.rewriteScoped(source,"string","title","heading") { true }
            }.isFailure)
        }
    }

    private fun fixture(block: (File, File, File) -> Unit) {
        val root = Files.createTempDirectory("cross-resource-rename").toFile()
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
            put("lib/src/main/res/values/strings.xml","<resources><string name=\"title\">Title</string></resources>")
            val active = put("lib/src/main/res/layout/screen.xml","<View text=\"@string/title\"/>")
            val code = put("app/src/main/java/example/app/Screen.kt","package example.app\nimport example.lib.R\nval titleId = R.string.title")
            block(root,active,code)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun plan(root: File, active: File): XmlResourceRename.Plan {
        val source = active.readText()
        return XmlResourceRename.plan(root,source,source.indexOf("@string/title")+2,active,"heading")
    }

    @Test fun explicitLibraryRWorksWithoutModeAndConsumerResources() = fixture { root, active, code ->
        val result = plan(root,active)
        assertTrue(result.changes.single { it.file == code }.after.contains("R.string.heading"))
        assertTrue(result.changes.any { it.file.name == "strings.xml" && it.after.contains("name=\"heading\"") })
        assertTrue(result.changes.single { it.file == active }.after.contains("@string/heading"))
        assertTrue(code.readText().contains("R.string.title"))
    }

    @Test fun implicitAppRRequiresTransitiveMode() = fixture { root, active, code ->
        code.writeText("package example.app\nval titleId = R.string.title")
        assertTrue(runCatching { plan(root,active) }.isFailure)
        File(root,"gradle.properties").writeText("android.nonTransitiveRClass=true")
        assertTrue(runCatching { plan(root,active) }.isFailure)
        File(root,"gradle.properties").writeText("android.nonTransitiveRClass=false")
        assertTrue(plan(root,active).changes.single { it.file == code }.after.contains("R.string.heading"))
    }
}
