package com.techwithkaushik.composeliveeditor.compiler

import java.io.File

object PreviewSourceSets {
    fun select(main: File, buildType: String, flavors: List<String>): List<File> {
        require(buildType.matches(Regex("[A-Za-z][A-Za-z0-9_]*"))) { "Invalid build type" }
        require(flavors.all { it.matches(Regex("[A-Za-z][A-Za-z0-9_]*")) }) { "Invalid flavor name" }
        if (main.name != "main" || main.parentFile?.name != "src") return listOf(main)
        val combined = flavors.mapIndexed { index, name ->
            if (index == 0) name else name.replaceFirstChar { it.uppercaseChar() }
        }.joinToString("")
        val variant = combined + buildType.replaceFirstChar { it.uppercaseChar() }
        val names = listOf("main") + flavors.reversed() +
            listOfNotNull(combined.takeIf { flavors.size > 1 }, buildType, variant.takeIf { combined.isNotEmpty() })
        return names.distinct().map { File(main.parentFile, it) }.filter { it.isDirectory }
    }

    fun sources(sets: List<File>): List<File> =
        sets.flatMap { listOf(File(it, "java"), File(it, "kotlin")) }.filter { it.isDirectory }

    fun resources(sets: List<File>): List<File> =
        sets.map { File(it, "res") }.filter { it.isDirectory && it.walkTopDown().any { f -> f.isFile } }

    fun assets(sets: List<File>): List<File> =
        sets.map { File(it, "assets") }.filter { it.isDirectory }
}
