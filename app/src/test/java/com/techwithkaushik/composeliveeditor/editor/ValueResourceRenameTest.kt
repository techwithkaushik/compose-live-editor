package com.techwithkaushik.composeliveeditor.editor

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ValueResourceRenameTest {
    private fun put(root: File, path: String, value: String): File = File(root,path).apply {
        parentFile.mkdirs()
        writeText(value)
    }

    private fun fixture(block: (File) -> Unit) {
        val root = Files.createTempDirectory("value-resource-rename").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    private fun plan(root: File, active: File, reference: String, replacement: String): XmlResourceRename.Plan {
        val source = active.readText()
        val start = source.indexOf(reference)
        check(start >= 0)
        return XmlResourceRename.plan(root,source,start+2,active,replacement)
    }

    @Test fun renameAliasAndMetadataOnlyInOwningModule() = fixture { root ->
        put(root,"settings.gradle.kts","include(\":app\", \":lib\", \":other\")")
        put(root,"app/build.gradle.kts","android { namespace = \"example.app\" }\ndependencies { implementation(project(\":lib\")); implementation(project(\":other\")) }")
        for (module in listOf("app","lib","other")) {
            put(root,"$module/src/main/AndroidManifest.xml","<manifest/>")
            if (module != "app") put(root,"$module/build.gradle.kts","android { namespace = \"example.$module\" }")
        }
        val active = put(root,"app/src/main/res/layout/view.xml","<View text=\"@example.lib:string/title\" other=\"@example.other:string/title\"/>")
        val values = put(root,"lib/src/main/res/values/strings.xml","""
            <resources>
                <string name="base">Base</string>
                <item name='title' type="string">@string/base</item>
                <item type="color" name="title">#ffffff</item>
                <item type="string" name="linked">@string/title</item>
                <style name="Theme">
                    <item name="title">literal</item>
                </style>
            </resources>
        """.trimIndent())
        val metadata = put(root,"lib/src/main/res/values/public.xml","""
            <resources>
                <public id="0x7f100001" name="title" type="string"/>
                <public name="title" type="color"/>
                <java-symbol type="string" name="title"/>
                <public-group type="string" first-id="0x7f100002">
                    <public name="title"/>
                </public-group>
                <overlayable name="Theme">
                    <policy type="public"><item type="string" name="title"/></policy>
                </overlayable>
                <!-- <public type="string" name="title"/> -->
            </resources>
        """.trimIndent())
        val unrelated = put(root,"other/src/main/res/values/strings.xml","<resources><item type=\"string\" name=\"title\">Other</item><public type=\"string\" name=\"title\"/></resources>")
        val originalOther = unrelated.readText()
        val result = plan(root,active,"@example.lib:string/title","heading")
        XmlResourceRename.apply(result)
        assertTrue(values.readText().contains("<item name='heading' type=\"string\">@string/base</item>"))
        assertTrue(values.readText().contains("<item type=\"color\" name=\"title\">"))
        assertTrue(values.readText().contains("<item name=\"title\">literal</item>"))
        assertTrue(values.readText().contains("<item type=\"string\" name=\"linked\">@string/heading</item>"))
        assertTrue(metadata.readText().contains("id=\"0x7f100001\" name=\"heading\" type=\"string\""))
        assertTrue(metadata.readText().contains("<public name=\"title\" type=\"color\"/>"))
        assertTrue(metadata.readText().contains("<java-symbol type=\"string\" name=\"heading\"/>"))
        assertTrue(metadata.readText().contains("<public name=\"heading\"/>"))
        assertTrue(metadata.readText().contains("<policy type=\"public\"><item type=\"string\" name=\"heading\"/>"))
        assertTrue(metadata.readText().contains("<!-- <public type=\"string\" name=\"title\"/> -->"))
        assertEquals(originalOther,unrelated.readText())
    }

    @Test fun metadataAloneDoesNotDeclareResource() = fixture { root ->
        put(root,"settings.gradle.kts","include(\":app\", \":lib\")")
        put(root,"app/build.gradle.kts","android { namespace = \"example.app\" }\ndependencies { implementation(project(\":lib\")) }")
        put(root,"lib/build.gradle.kts","android { namespace = \"example.lib\" }")
        put(root,"lib/src/main/AndroidManifest.xml","<manifest/>")
        put(root,"app/src/main/AndroidManifest.xml","<manifest/>")
        put(root,"lib/src/main/res/values/public.xml","<resources><public type=\"string\" name=\"title\"/></resources>")
        val active = put(root,"app/src/main/res/layout/view.xml","<View text=\"@example.lib:string/title\"/>")
        assertTrue(runCatching { plan(root,active,"@example.lib:string/title","heading") }.isFailure)
    }

    @Test fun explicitIdDeclarationAndPublicIdRename() = fixture { root ->
        val active = put(root,"src/main/res/layout/view.xml","<View id=\"@id/title\"/>")
        val values = put(root,"src/main/res/values/ids.xml","<resources><item name=\"title\" type=\"id\"/><public type=\"id\" name=\"title\" id=\"0x7f010002\"/></resources>")
        XmlResourceRename.apply(plan(root,active,"@id/title","heading"))
        assertTrue(active.readText().contains("@id/heading"))
        assertTrue(values.readText().contains("<item name=\"heading\" type=\"id\"/>"))
        assertTrue(values.readText().contains("<public type=\"id\" name=\"heading\" id=\"0x7f010002\"/>"))
    }

    @Test fun destinationMetadataCollisionCancelsRename() = fixture { root ->
        val active = put(root,"src/main/res/layout/view.xml","<View text=\"@string/title\"/>")
        val values = put(root,"src/main/res/values/strings.xml","<resources><item type=\"string\" name=\"title\">text</item><public type=\"string\" name=\"heading\"/></resources>")
        assertTrue(runCatching { plan(root,active,"@string/title","heading") }.isFailure)
        assertTrue(values.readText().contains("name=\"title\""))
    }
}
