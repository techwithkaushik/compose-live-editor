package com.techwithkaushik.composeliveeditor

import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.techwithkaushik.composeliveeditor.compiler.*
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun XmlPreviewPanel(source: String, file: File?, workspace: File, modifier: Modifier = Modifier, onClose: () -> Unit) {
    val context = LocalContext.current
    var build by remember { mutableStateOf<XmlPreviewEngine.Build?>(null) }
    var rendered by remember { mutableStateOf<XmlPreviewEngine.Rendered?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val libraryStore = remember(context, workspace) { PreviewLibraryStore(context, workspace) }
    var importedLibraries by remember(libraryStore) { mutableStateOf(libraryStore.list()) }
    var importError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            importing = true
            importError = null
            try {
                withContext(Dispatchers.IO) { uris.forEach { libraryStore.import(it) } }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { importError = e.message ?: "Library import failed" }
            finally { importedLibraries = libraryStore.list(); importing = false }
        }
    }
    val preferences = remember(context) { context.getSharedPreferences("xml_preview", 0) }
    val settingsKey = remember(file, workspace) { (file?.absolutePath ?: workspace.absolutePath) }
    var theme by remember(settingsKey) { mutableStateOf(preferences.getString("$settingsKey:theme", "").orEmpty()) }
    var dependencies by remember(settingsKey) { mutableStateOf(preferences.getString("$settingsKey:dependencies", "").orEmpty()) }
    var offline by remember(settingsKey) { mutableStateOf(preferences.getBoolean("$settingsKey:offline", false)) }
    var repositories by remember(settingsKey) { mutableStateOf(preferences.getString("$settingsKey:repositories", "").orEmpty()) }
    var buildType by remember(settingsKey) { mutableStateOf(preferences.getString("$settingsKey:buildType", "debug").orEmpty()) }
    var flavors by remember(settingsKey) { mutableStateOf(preferences.getString("$settingsKey:flavors", "").orEmpty()) }
    LaunchedEffect(settingsKey, theme, dependencies, offline, repositories, buildType, flavors) {
        preferences.edit().putString("$settingsKey:theme", theme)
            .putString("$settingsKey:dependencies", dependencies)
            .putBoolean("$settingsKey:offline", offline).putString("$settingsKey:repositories", repositories).putString("$settingsKey:buildType", buildType).putString("$settingsKey:flavors", flavors).apply()
    }

    var widthDp by rememberSaveableDevice(settingsKey, "width", "360", preferences)
    var heightDp by rememberSaveableDevice(settingsKey, "height", "640", preferences)
    var density by rememberSaveableDevice(settingsKey, "density", "160", preferences)
    var fontScale by rememberSaveableDevice(settingsKey, "fontScale", "1.0", preferences)
    var locale by rememberSaveableDevice(settingsKey, "locale", "", preferences)
    var night by rememberSaveableDevice(settingsKey, "night", "system", preferences)
    val device = remember(widthDp, heightDp, density, fontScale, locale, night) {
        runCatching { PreviewDeviceConfiguration(widthDp.toInt(), heightDp.toInt(), density.toInt(), fontScale.toFloat(), locale.trim(), night) }
    }
    DisposableEffect(Unit) {
        onDispose { rendered?.close(); build?.close() }
    }
    LaunchedEffect(source, file, theme, dependencies, offline, repositories, buildType, flavors, importedLibraries, device) {
        delay(700)
        busy = true
        error = null
        var candidate: XmlPreviewEngine.Build? = null
        var packageName = "preview.project"
        val repositorySnapshot = repositories
        val librarySnapshot = importedLibraries
        val selectedType = buildType.trim()
        val selectedFlavors = flavors.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        try {
            val configuredContext = device.getOrThrow().apply(context)
            val endpoints = repositorySnapshot.lineSequence().map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }.toList()
            val platforms = AndroidJarProvider(File(context.filesDir, "sdk"), context.assets)
            val compiler = Aapt2Compiler(NativeToolRunner(context))
            val resolver = MavenDependencyResolver(MavenArtifactCache(File(context.filesDir, "maven"),
                (MavenArtifactCache.DEFAULT_REPOSITORIES + endpoints).distinct()))
            val engine = XmlPreviewEngine(ResourceApkBuilder(DependencyManager(resolver, compiler), compiler, platforms), platforms)
            val layout = file?.nameWithoutExtension ?: "preview"
            require(layout.matches(Regex("[a-z][a-z0-9_]*"))) { "Invalid Android layout filename" }
            withContext(Dispatchers.IO + NonCancellable) {
                val root = File(context.cacheDir, "xml-preview").apply { mkdirs() }
                val staging = java.nio.file.Files.createTempDirectory(root.toPath(), "input-").toFile()
                try {
                    val res = File(staging, "res").apply { mkdirs() }
                    val project = PreviewProjectDiscovery().discover(file, workspace, selectedType, selectedFlavors)
                    val modules = linkedMapOf<File, PreviewProjectDiscovery.Project>()
                    fun collect(module: PreviewProjectDiscovery.Project) {
                        module.modules.forEach(::collect)
                        modules[module.main.canonicalFile] = module
                    }
                    project?.modules.orEmpty().forEach(::collect)
                    val moduleList = modules.values.toList()
                    packageName = project?.packageName ?: "preview.project"
                    val sets = project?.let { PreviewSourceSets.select(it.main, selectedType, selectedFlavors) }.orEmpty()
                    val variantSets = sets.drop(1)
                    val original = project?.main?.resolve("res") ?: file?.parentFile?.parentFile
                    if (original?.name == "res" && original.isDirectory) original.copyRecursively(res, overwrite = true)
                    val edited = File(staging, "edited-res")
                    val qualifier = file?.parentFile?.name?.takeIf { it == "layout" || it.startsWith("layout-") } ?: "layout"
                    File(edited, qualifier).apply { mkdirs() }.resolve("$layout.xml").writeText(source)
                    if (!res.walkTopDown().any { it.isFile }) edited.copyRecursively(res, overwrite = true)
                    val manifest = File(staging, "AndroidManifest.xml")
                    manifest.writeText("<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"$packageName\"><application/></manifest>")
                    project?.let {
                        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                        val document = factory.newDocumentBuilder().parse(it.manifest)
                        document.documentElement.setAttribute("package", packageName)
                        javax.xml.transform.TransformerFactory.newInstance().newTransformer().transform(
                            javax.xml.transform.dom.DOMSource(document), javax.xml.transform.stream.StreamResult(manifest))
                    }
                    val roots = dependencies.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map {
                        val parts = it.split(':')
                        require(parts.size == 3) { "Use group:artifact:version: $it" }
                        MavenDependencyResolver.Dependency(MavenArtifactCache.Coordinate(parts[0], parts[1], parts[2]))
                    }.toList()
                    val libs = File(workspace, "libs").listFiles().orEmpty().filter { it.isFile && it.extension in setOf("aar", "jar") }
                    candidate = engine.build(XmlPreviewEngine.Request(ResourceApkBuilder.Request(
                        resourceDirectory = res, manifest = manifest, mavenDependencies = (roots + project?.dependencies.orEmpty() + moduleList.flatMap { it.dependencies }).distinctBy { it.coordinate.group to it.coordinate.artifact },
                        localLibraries = (librarySnapshot + libs + project?.libraries.orEmpty() + moduleList.flatMap { it.libraries }).distinct(), assets = project?.assets, offline = offline, projectModules = moduleList, resourceOverlays = PreviewSourceSets.resources(variantSets) + edited, assetOverlays = PreviewSourceSets.assets(variantSets), manifestOverlays = variantSets.map { File(it, "AndroidManifest.xml") }.filter { it.isFile },
                        compileSdk = project?.compileSdk ?: 36, minSdk = project?.minSdk ?: 26, targetSdk = project?.targetSdk ?: 36
                    ), sourceDirectories = (PreviewSourceSets.sources(sets) + moduleList.flatMap { it.sources }).distinct()), root)
                } finally { staging.deleteRecursively() }
            }
            currentCoroutineContext().ensureActive()
            val next = engine.render(configuredContext, checkNotNull(candidate), packageName, layout, theme.trim().ifEmpty { null })
            rendered?.close()
            build?.close()
            build = candidate
            candidate = null
            rendered = next
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
        catch (e: LinkageError) { error = e.message ?: e.javaClass.simpleName }
        finally { candidate?.close(); busy = false }
    }
    var showSettings by remember { mutableStateOf(false) }
    Surface(modifier = modifier, tonalElevation = 2.dp) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("XML live preview", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { showSettings = !showSettings }) { Text("Settings") }
                TextButton(onClick = onClose) { Text("Close") }
            }
            if (showSettings) Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            Text("Device configuration", style = MaterialTheme.typography.titleSmall)
            Row {
                OutlinedTextField(widthDp, { widthDp = it }, Modifier.weight(1f), label = { Text("Width dp") }, singleLine = true)
                OutlinedTextField(heightDp, { heightDp = it }, Modifier.weight(1f), label = { Text("Height dp") }, singleLine = true)
            }
            TextButton(onClick = { val old = widthDp; widthDp = heightDp; heightDp = old }) { Text("Rotate") }
            OutlinedTextField(density, { density = it }, label = { Text("Density dpi") }, singleLine = true)
            OutlinedTextField(fontScale, { fontScale = it }, label = { Text("Font scale") }, singleLine = true)
            OutlinedTextField(locale, { locale = it }, label = { Text("Locale (e.g. hi-IN)") }, singleLine = true)
            Row { listOf("system", "light", "dark").forEach { mode ->
                FilterChip(selected = night == mode, onClick = { night = mode }, label = { Text(mode) })
            } }
            Text("Imported libraries", style = MaterialTheme.typography.titleSmall)
            Text("Only import trusted libraries: preview executes their code.")
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing && !busy) { Text("Import AAR / JAR") }
            importedLibraries.forEach { library ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(library.name, Modifier.weight(1f))
                    TextButton(enabled = !importing && !busy, onClick = {
                        try { libraryStore.remove(library); importedLibraries = libraryStore.list() }
                        catch (e: Exception) { importError = e.message }
                    }) { Text("Remove") }
                }
            }
            importError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(dependencies, { dependencies = it }, label = { Text("Maven dependencies (one per line)") })
            OutlinedTextField(repositories, { repositories = it }, label = { Text("Additional trusted HTTPS Maven repositories") })
            OutlinedTextField(buildType, { buildType = it }, label = { Text("Build type") }, singleLine = true)
            OutlinedTextField(flavors, { flavors = it }, label = { Text("Flavors (dimension order, comma separated)") })
            Text("Automatic theme uses the merged Android manifest.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(theme, { theme = it }, label = { Text("Theme override (blank = automatic)") }, singleLine = true)
            Row { Checkbox(offline, { offline = it }); Text("Offline cache") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 4) }
            val view = rendered?.view
            AndroidView(factory = { FrameLayout(it) }, modifier = Modifier.fillMaxWidth().weight(1f), update = { frame ->
                if (frame.childCount != 1 || frame.getChildAt(0) !== view) {
                    frame.removeAllViews()
                    if (view != null) {
                        (view.parent as? android.view.ViewGroup)?.removeView(view)
                        frame.addView(view)
                    }
                }
            })
        }
    }
}

@Composable
private fun rememberSaveableDevice(key: String, field: String, fallback: String, preferences: android.content.SharedPreferences): MutableState<String> {
    val state = remember(key, field) { mutableStateOf(preferences.getString("$key:$field", fallback) ?: fallback) }
    LaunchedEffect(key, field, state.value) {
        preferences.edit().putString("$key:$field", state.value).apply()
    }
    return state
}
