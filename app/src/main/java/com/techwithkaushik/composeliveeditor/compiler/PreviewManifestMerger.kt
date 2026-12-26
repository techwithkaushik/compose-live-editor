package com.techwithkaushik.composeliveeditor.compiler

import com.android.manifmerger.ManifestMerger2
import com.android.manifmerger.ManifestSystemProperty
import com.android.manifmerger.MergingReport
import com.android.utils.ILogger
import java.io.File
import java.util.Locale

class PreviewManifestMerger {
    fun merge(
        main: File,
        libraries: List<File>,
        output: File,
        placeholders: Map<String, String>,
        minSdk: Int,
        targetSdk: Int
    ): File {
        require(main.isFile && libraries.all { it.isFile })
        val messages = mutableListOf<String>()
        val logger = object : ILogger {
            private fun record(message: String?, args: Array<out Any?>) {
                if (message != null) messages.add(
                    runCatching { String.format(Locale.ROOT, message, *args) }.getOrDefault(message)
                )
            }
            override fun error(t: Throwable?, msgFormat: String?, vararg args: Any?) {
                record(msgFormat, args)
                t?.message?.let { messages.add(it) }
            }
            override fun warning(msgFormat: String, vararg args: Any?) = record(msgFormat, args)
            override fun info(msgFormat: String, vararg args: Any?) = record(msgFormat, args)
            override fun verbose(msgFormat: String, vararg args: Any?) = record(msgFormat, args)
        }
        val merger = ManifestMerger2.newMerger(main, logger, ManifestMerger2.MergeType.APPLICATION)
            .setOverride(ManifestSystemProperty.UsesSdk.MIN_SDK_VERSION, minSdk.toString())
            .setOverride(ManifestSystemProperty.UsesSdk.TARGET_SDK_VERSION, targetSdk.toString())
        libraries.forEach { merger.addLibraryManifest(it) }
        placeholders.forEach { (key, value) -> merger.setPlaceHolderValue(key, value) }
        val report = merger.merge()
        check(!report.result.isError) {
            "Manifest merge failed: ${report.reportString}\n${messages.joinToString("\n")}"
        }
        val merged = checkNotNull(report.getMergedDocument(MergingReport.MergedManifestKind.MERGED))
        output.writeText(merged, Charsets.UTF_8)
        return output
    }
}
