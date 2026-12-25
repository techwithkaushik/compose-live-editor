package com.techwithkaushik.composeliveeditor

import android.os.Bundle
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Undo
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import com.techwithkaushik.composeliveeditor.engine.ComposePreviewContent
import com.techwithkaushik.composeliveeditor.engine.ComposeSourceEngine
import com.techwithkaushik.composeliveeditor.engine.PreviewParseResult
import com.techwithkaushik.composeliveeditor.editor.ComposeEditorLanguageTools
import com.techwithkaushik.composeliveeditor.editor.SoraCodeEditor

private const val EDITOR_PREFERENCES = "compose_live_editor_session"
private const val KEY_SOURCE = "source"
private const val KEY_SELECTED_PREVIEW = "selected_preview"
private const val KEY_SHOW_PREVIEW = "show_preview"

private const val STARTER_SOURCE = """import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.tooling.preview.Preview

@Preview(showBackground = true)
@Composable
fun MyScreen() {
    var count by remember { mutableIntStateOf(0) }
    Column {
        Text("Count: ${'$'}count")
        Button(onClick = { count++ }) { Text("Increment") }
        Button(onClick = { count-- }) { Text("Decrement") }
    }
}"""

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { ComposeEditorApp() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposeEditorApp() {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) {
        context.getSharedPreferences(EDITOR_PREFERENCES, Context.MODE_PRIVATE)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var source by remember {
        mutableStateOf(preferences.getString(KEY_SOURCE, null) ?: STARTER_SOURCE)
    }
    var showPreview by remember {
        mutableStateOf(preferences.getBoolean(KEY_SHOW_PREVIEW, false))
    }
    var previewResult by remember { mutableStateOf<PreviewParseResult?>(null) }
    var selectedPreviewName by remember {
        mutableStateOf(preferences.getString(KEY_SELECTED_PREVIEW, null))
    }
    var showFileManager by rememberSaveable { mutableStateOf(false) }
    var activeFile by remember { mutableStateOf<File?>(null) }
    var isDirty by remember { mutableStateOf(false) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    val editorController = remember { com.techwithkaushik.composeliveeditor.editor.SoraEditorController() }
    val coroutineScope = rememberCoroutineScope()
    val workspaceDirectory = remember(context) { File(context.filesDir, "workspace").apply { mkdirs() } }
    var darkTheme by rememberSaveable { mutableStateOf(false) }
    val currentSource = rememberUpdatedState(source)
    val currentPreviewName = rememberUpdatedState(selectedPreviewName)
    val currentShowPreview = rememberUpdatedState(showPreview)
    val persistSession: (flushToDisk: Boolean) -> Unit = { flushToDisk ->
        val editor = preferences.edit()
            .putString(KEY_SOURCE, currentSource.value)
            .putString(KEY_SELECTED_PREVIEW, currentPreviewName.value)
            .putBoolean(KEY_SHOW_PREVIEW, currentShowPreview.value)
        if (flushToDisk) editor.commit() else editor.apply()
    }

    // Debounced autosave protects the editor from losing recent edits while avoiding
    // a disk write for every keystroke.
    LaunchedEffect(source, selectedPreviewName, showPreview) {
        delay(350)
        persistSession(false)
    }

    LaunchedEffect(workspaceDirectory) {
        withContext(Dispatchers.IO) {
            runCatching {
                if (!workspaceDirectory.exists()) workspaceDirectory.mkdirs()
                val starterFile = File(workspaceDirectory, "Main.kt")
                if (!starterFile.exists()) starterFile.writeText(STARTER_SOURCE)
                starterFile
            }
        }.onSuccess { starterFile ->
            if (activeFile == null && source == STARTER_SOURCE) activeFile = starterFile
        }
    }

    LaunchedEffect(source, activeFile) {
        val file = activeFile ?: return@LaunchedEffect
        val snapshot = source
        delay(450)
        val saved = withContext(Dispatchers.IO) {
            runCatching {
                val root = workspaceDirectory.canonicalFile.toPath()
                val target = file.canonicalFile.toPath()
                check(target.startsWith(root)) { "File is outside the workspace" }
                file.parentFile?.mkdirs()
                file.writeText(snapshot)
            }
        }
        if (saved.isSuccess && source == snapshot) isDirty = false
    }

    val saveCurrentFile: () -> Unit = {
        val snapshot = source
        val currentTarget = activeFile
        coroutineScope.launch {
            val savedFile = withContext(Dispatchers.IO) {
                runCatching {
                    val root = workspaceDirectory.canonicalFile
                    check(root.exists() || root.mkdirs()) { "Unable to create workspace" }
                    val target = currentTarget ?: run {
                        var candidate = File(root, "Untitled.kt")
                        var suffix = 1
                        while (candidate.exists()) {
                            candidate = File(root, "Untitled-$suffix.kt")
                            suffix++
                        }
                        candidate
                    }
                    val canonicalTarget = target.canonicalFile
                    check(canonicalTarget.toPath().startsWith(root.canonicalFile.toPath())) {
                        "File is outside the workspace"
                    }
                    canonicalTarget.parentFile?.mkdirs()
                    canonicalTarget.writeText(snapshot)
                    check(
                        preferences.edit()
                            .putString(KEY_SOURCE, snapshot)
                            .putString(KEY_SELECTED_PREVIEW, selectedPreviewName)
                            .putBoolean(KEY_SHOW_PREVIEW, showPreview)
                            .commit()
                    ) { "Unable to persist editor session" }
                    canonicalTarget
                }
            }
            savedFile.onSuccess { file ->
                activeFile = file
                isDirty = source != snapshot
                Toast.makeText(context, "Saved ${file.name}", Toast.LENGTH_SHORT).show()
            }.onFailure { failure ->
                Toast.makeText(context, "Save failed: ${failure.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // Flush the latest editor session when the app goes to the background or
    // the composition is disposed (configuration change / activity recreation).
    DisposableEffect(lifecycleOwner, preferences) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) persistSession(true)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            persistSession(true)
        }
    }

    var renameOpen by remember { mutableStateOf(false) }
    var renameName by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf("") }
    var renameBusy by remember { mutableStateOf(false) }
    var renamePlan by remember { mutableStateOf<com.techwithkaushik.composeliveeditor.editor.XmlResourceRename.Plan?>(null) }
    var renameCursor by remember { mutableStateOf(0) }
    var renameOpen by remember { mutableStateOf(false) }
    var renameName by remember { mutableStateOf("") }
    var renameCursor by remember { mutableStateOf(0) }
    var renamePlan by remember { mutableStateOf<com.techwithkaushik.composeliveeditor.editor.XmlResourceRename.Plan?>(null) }
    var renameBusy by remember { mutableStateOf(false) }
    var renameError by remember { mutableStateOf("") }
    var referenceResults by remember { mutableStateOf(emptyList<com.techwithkaushik.composeliveeditor.editor.XmlReferenceFinder.Reference>()) }
    var definitionTargets by remember { mutableStateOf(emptyList<com.techwithkaushik.composeliveeditor.editor.XmlDefinitionFinder.Target>()) }
    var pendingLine by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(activeFile, pendingLine) {
        val line = pendingLine ?: return@LaunchedEffect
        delay(100)
        editorController.goToLine(line)
        pendingLine = null
    }
    val xmlMode = activeFile?.extension.equals("xml", ignoreCase = true)
    LaunchedEffect(source, selectedPreviewName, showPreview, xmlMode) {
        previewResult = if (showPreview && !xmlMode) {
            ComposeSourceEngine.parse(source, selectedPreviewName)
        } else {
            null
        }
    }

    var xmlKeywords by remember { mutableStateOf(emptyArray<String>()) }
    LaunchedEffect(xmlMode, activeFile, workspaceDirectory, source) {
        if (xmlMode) {
            delay(600)
            xmlKeywords = withContext(Dispatchers.IO) {
                val local = workspaceDirectory.walkTopDown().maxDepth(12)
                    .onEnter { it.name !in setOf(".git", ".gradle", "build") }
                    .filter { it.isFile && it.extension in setOf("aar", "jar") }.take(256).toList()
                val cached = File(context.filesDir, "maven").walkTopDown()
                    .filter { it.isFile && it.extension in setOf("aar", "jar") }.take(192).toList()
                val sdk = File(context.filesDir, "sdk/platforms").walkTopDown()
                    .filter { it.isFile && it.name == "android.jar" }.take(16).toList()
                val imported = com.techwithkaushik.composeliveeditor.compiler.PreviewLibraryStore(context, workspaceDirectory).list()
                val archiveSymbols = com.techwithkaushik.composeliveeditor.editor.XmlArchiveSymbols.collect(sdk + local + imported + cached)
                (com.techwithkaushik.composeliveeditor.editor.XmlCompletionCatalog.keywords(workspaceDirectory).asList() + archiveSymbols).distinct().toTypedArray()
            }
        }
    }
    var xmlDiagnostics by remember { mutableStateOf(emptyList<com.techwithkaushik.composeliveeditor.editor.EditorDiagnostic>()) }
    LaunchedEffect(source, xmlMode, xmlKeywords, activeFile) {
        xmlDiagnostics = emptyList()
        if (xmlMode) {
            delay(350)
            xmlDiagnostics = withContext(Dispatchers.Default) {
                val syntax = com.techwithkaushik.composeliveeditor.editor.XmlDiagnostics.analyze(source)
                if (syntax.any { it.severity == com.techwithkaushik.composeliveeditor.editor.DiagnosticSeverity.ERROR }) syntax
                else syntax + com.techwithkaushik.composeliveeditor.editor.XmlResourceDiagnostics.analyze(source, xmlKeywords) +
                    (if (activeFile?.parentFile?.name?.let { it == "layout" || it.startsWith("layout-") } == true)
                        com.techwithkaushik.composeliveeditor.editor.XmlWidgetDiagnostics.analyze(source, xmlKeywords)
                    else emptyList())
            }
        }
    }
    val diagnostics = if (xmlMode) xmlDiagnostics else remember(source) { ComposeEditorLanguageTools.analyze(source) }
    BackHandler(enabled = showFileManager || showPreview) {
        if (showFileManager) showFileManager = false else showPreview = false
    }

    MaterialTheme(colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme()) {
    if (renameOpen) androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!renameBusy) renameOpen = false },
        title = { Text(if (renamePlan == null) "Rename resource ID" else "Review rename changes") },
        text = {
            Column {
                val plan = renamePlan
                if (plan == null) {
                    androidx.compose.material3.OutlinedTextField(value = renameName,
                        onValueChange = { renameName = it; renameError = "" },
                        enabled = !renameBusy, label = { Text("New resource name") }, singleLine = true)
                } else {
                    Text(plan.oldName + " → " + plan.newName)
                    Column(Modifier.height(240.dp).verticalScroll(rememberScrollState())) {
                        plan.changes.forEach { change ->
                            Text(change.file.relativeTo(workspaceDirectory).path)
                            val before = change.before.lines()
                            val after = change.after.lines()
                            before.indices.filter { before[it] != after.getOrNull(it) }.take(30).forEach { index ->
                                Text("- " + before[index], color = MaterialTheme.colorScheme.error)
                                Text("+ " + after.getOrElse(index) { "" })
                            }
                        }
                    }
                }
                if (renameError.isNotEmpty()) Text(renameError, color = MaterialTheme.colorScheme.error)
                if (renameBusy) androidx.compose.material3.LinearProgressIndicator()
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = !renameBusy && renameName.isNotBlank(), onClick = {
                val snapshot = source
                val origin = activeFile
                val plan = renamePlan
                val name = renameName
                renameBusy = true
                renameError = ""
                coroutineScope.launch {
                    if (plan == null) {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { com.techwithkaushik.composeliveeditor.editor.XmlResourceRename.plan(workspaceDirectory, snapshot, renameCursor, origin, name) }
                        }
                        if (source == snapshot && activeFile == origin) result.onSuccess { renamePlan = it }
                            .onFailure { renameError = it.message ?: "Rename planning failed" }
                        else renameError = "Editor changed; retry"
                    } else {
                        val activeChange = plan.changes.firstOrNull { it.file == origin }
                        if (activeChange != null && activeChange.before != snapshot) {
                            renameError = "Editor changed; regenerate preview"
                            renamePlan = null
                        } else {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { com.techwithkaushik.composeliveeditor.editor.XmlResourceRename.apply(plan) }
                            }
                            result.onSuccess {
                                if (activeFile == origin && source == snapshot && activeChange != null) {
                                    source = activeChange.after
                                    isDirty = false
                                }
                                renameOpen = false
                                renamePlan = null
                            }.onFailure { renameError = it.message ?: "Rename failed"; renamePlan = null }
                        }
                    }
                    renameBusy = false
                }
            }) { Text(if (renamePlan == null) "Preview" else "Apply rename") }
        },
        dismissButton = { androidx.compose.material3.TextButton(enabled = !renameBusy, onClick = { renameOpen = false; renamePlan = null }) { Text("Cancel") } }
    )
    if (renameOpen) androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!renameBusy) renameOpen = false },
        title = { Text("Rename resource") },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(
                    value = renameName, onValueChange = { renameName = it; renamePlan = null; renameError = "" },
                    enabled = !renameBusy, singleLine = true, label = { Text("New ID") }
                )
                if (renameError.isNotEmpty()) Text(renameError, color = MaterialTheme.colorScheme.error)
                renamePlan?.let { plan ->
                    Text(plan.oldName + " → " + plan.newName + " (" + plan.changes.size + " edits, " + plan.moves.size + " moves)")
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.height(240.dp)) {
                        items(plan.moves.size) { index ->
                            val move = plan.moves[index]
                            Text(move.from.relativeTo(workspaceDirectory).path + " → " + move.to.name)
                        }
                        items(plan.changes.size) { index ->
                            val change = plan.changes[index]
                            Column {
                                Text(change.file.relativeTo(workspaceDirectory).path)
                                val before = change.before.lines()
                                val after = change.after.lines()
                                before.indices.filter { before[it] != after.getOrNull(it) }.take(20).forEach { line ->
                                    Text("- " + before[line], color = MaterialTheme.colorScheme.error)
                                    Text("+ " + after.getOrElse(line) { "" })
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = !renameBusy && renameName.isNotBlank(), onClick = {
                val snapshot = source
                val origin = activeFile
                val plan = renamePlan
                val name = renameName
                val cursor = renameCursor
                renameBusy = true
                renameError = ""
                coroutineScope.launch {
                    try {
                        if (plan == null) {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { com.techwithkaushik.composeliveeditor.editor.XmlResourceRename.plan(workspaceDirectory, snapshot, cursor, origin, name) }
                            }
                            if (source == snapshot && activeFile == origin) result.onSuccess { renamePlan = it }
                                .onFailure { renameError = it.message ?: "Rename planning failed" }
                        } else {
                            val activeChange = plan.changes.firstOrNull { it.file == origin }
                            if (activeChange != null && activeChange.before != snapshot) {
                                renamePlan = null
                                renameError = "Source changed; regenerate preview"
                            } else {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { com.techwithkaushik.composeliveeditor.editor.XmlResourceRename.apply(plan) }
                                }
                                result.onSuccess {
                                    if (activeFile == origin && source == snapshot && activeChange != null) {
                                        source = activeChange.after
                                        isDirty = false
                                    }
                                    if (activeFile == origin && source == (activeChange?.after ?: snapshot)) {
                                        plan.moves.firstOrNull { it.from == origin }?.let { activeFile = it.to }
                                    }
                                    renameOpen = false
                                    renamePlan = null
                                }.onFailure { renameError = it.message ?: "Rename failed"; renamePlan = null }
                            }
                        }
                    } finally { renameBusy = false }
                }
            }) { Text(if (renameBusy) "Working…" else if (renamePlan == null) "Preview" else "Apply rename") }
        },
        dismissButton = { androidx.compose.material3.TextButton(enabled = !renameBusy, onClick = { renameOpen = false; renamePlan = null }) { Text("Cancel") } }
    )
    if (referenceResults.isNotEmpty()) androidx.compose.material3.AlertDialog(
        onDismissRequest = { referenceResults = emptyList() },
        title = { Text("Resource references (" + referenceResults.size + ")") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.height(300.dp)) {
                items(referenceResults.size) { index ->
                    val match = referenceResults[index]
                    androidx.compose.material3.TextButton(onClick = {
                        referenceResults = emptyList()
                        coroutineScope.launch {
                            val origin = activeFile
                            val snapshot = source
                            val loaded = withContext(Dispatchers.IO) {
                                runCatching {
                                    origin?.writeText(snapshot)
                                    if (match.file == origin) snapshot else match.file.readText()
                                }
                            }
                            if (activeFile == origin && source == snapshot) loaded.onSuccess {
                                activeFile = match.file
                                source = it
                                isDirty = false
                                pendingLine = match.line
                            }.onFailure { Toast.makeText(context, "Unable to open reference", Toast.LENGTH_SHORT).show() }
                        }
                    }) { Column { Text(match.file.relativeTo(workspaceDirectory).path + ":" + match.line + ":" + match.column); Text(match.preview, maxLines = 2) } }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { referenceResults = emptyList() }) { Text("Close") } }
    )
    if (definitionTargets.isNotEmpty()) androidx.compose.material3.AlertDialog(
        onDismissRequest = { definitionTargets = emptyList() },
        title = { Text("Go to definition") },
        text = {
            Column(Modifier.height(240.dp).verticalScroll(rememberScrollState())) {
                definitionTargets.forEach { target ->
                    androidx.compose.material3.TextButton(onClick = {
                        definitionTargets = emptyList()
                        coroutineScope.launch {
                            val origin = activeFile
                            val snapshot = source
                            val loaded = withContext(Dispatchers.IO) {
                                runCatching {
                                    origin?.writeText(snapshot)
                                    if (target.file == origin) snapshot else target.file.readText()
                                }
                            }
                            if (activeFile == origin && source == snapshot) loaded.onSuccess {
                                activeFile = target.file
                                source = it
                                isDirty = false
                                pendingLine = target.line
                            }.onFailure { Toast.makeText(context, "Unable to open definition", Toast.LENGTH_SHORT).show() }
                        }
                    }) { Text(target.file.relativeTo(workspaceDirectory).path + ":" + target.line) }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { definitionTargets = emptyList() }) { Text("Close") } }
    )
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(activeFile?.name ?: "Untitled", maxLines = 1)
                        Text(
                            if (isDirty) "Modified" else "Saved",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {},
                actions = {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = saveCurrentFile) {
                            Icon(Icons.Filled.Save, contentDescription = "Save")
                        }
                        IconButton(onClick = {
                            editorController.undo()
                            canUndo = editorController.canUndo()
                            canRedo = editorController.canRedo()
                        }, enabled = canUndo) {
                            Icon(Icons.Filled.Undo, contentDescription = "Undo")
                        }
                        IconButton(onClick = {
                            editorController.redo()
                            canUndo = editorController.canUndo()
                            canRedo = editorController.canRedo()
                        }, enabled = canRedo) {
                            Icon(Icons.Filled.Redo, contentDescription = "Redo")
                        }
                        if (xmlMode) androidx.compose.material3.TextButton(onClick = {
                            val snapshot = source
                            val origin = activeFile
                            coroutineScope.launch {
                                val formatted = withContext(Dispatchers.Default) {
                                    runCatching { com.techwithkaushik.composeliveeditor.editor.XmlFormatter.format(snapshot) }
                                }
                                if (activeFile == origin && source == snapshot) formatted.onSuccess {
                                    if (it != snapshot) { source = it; isDirty = true }
                                    else Toast.makeText(context, "No safe formatting changes", Toast.LENGTH_SHORT).show()
                                }.onFailure { Toast.makeText(context, it.message ?: "Formatting failed", Toast.LENGTH_SHORT).show() }
                            }
                        }) { Text("Format") }
                        if (xmlMode) androidx.compose.material3.TextButton(onClick = {
                            val snapshot = source
                            val origin = activeFile
                            val cursor = editorController.cursorOffset()
                            coroutineScope.launch {
                                val targets = withContext(Dispatchers.IO) {
                                    runCatching { com.techwithkaushik.composeliveeditor.editor.XmlDefinitionFinder.find(workspaceDirectory, snapshot, cursor) }.getOrDefault(emptyList())
                                }
                                if (activeFile == origin && source == snapshot) {
                                    definitionTargets = targets
                                    if (targets.isEmpty()) Toast.makeText(context, "Definition not found in workspace", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Text("Definition") }
                        if (xmlMode) androidx.compose.material3.TextButton(onClick = {
                            val snapshot = source
                            val origin = activeFile
                            val cursor = editorController.cursorOffset()
                            coroutineScope.launch {
                                val matches = withContext(Dispatchers.IO) {
                                    runCatching { com.techwithkaushik.composeliveeditor.editor.XmlReferenceFinder.find(workspaceDirectory, snapshot, cursor, origin) }.getOrDefault(emptyList())
                                }
                                if (source == snapshot && activeFile == origin) {
                                    referenceResults = matches
                                    if (matches.isEmpty()) Toast.makeText(context, "No resource references found", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Text("References") }
                        if (xmlMode) androidx.compose.material3.TextButton(onClick = {
                            renameCursor = editorController.cursorOffset()
                            renameName = ""
                            renameError = ""
                            renamePlan = null
                            renameOpen = true
                        }) { Text("Rename resource") }
                        if (xmlMode) androidx.compose.material3.TextButton(onClick = {
                            renameCursor = editorController.cursorOffset()
                            renameName = ""
                            renameError = ""
                            renamePlan = null
                            renameOpen = true
                        }) { Text("Rename ID") }
                        IconButton(onClick = { showFileManager = true }) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = "File explorer")
                        }
                        IconButton(onClick = { darkTheme = !darkTheme }) {
                            Icon(Icons.Filled.Brightness4, contentDescription = "Toggle theme")
                        }
                        IconButton(
                            onClick = {
                                if (!xmlMode) previewResult = ComposeSourceEngine.parse(source, selectedPreviewName)
                                showPreview = !showPreview
                            },
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Preview")
                        }
                    }
                },
            )
        },
        bottomBar = {
            HorizontalDivider()
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            var splitFraction by rememberSaveable { mutableFloatStateOf(0.5f) }
            val editorContent: @Composable () -> Unit = {
                SoraCodeEditor(
                    source = source,
                    xmlMode = xmlMode,
                    xmlKeywords = xmlKeywords,
                    onSourceChange = { updated ->
                        source = updated
                        isDirty = true
                        if (showPreview && !xmlMode) previewResult = ComposeSourceEngine.parse(updated, selectedPreviewName)
                    },
                    diagnostics = diagnostics,
                    darkTheme = darkTheme,
                    controller = editorController,
                    onHistoryChanged = { undoAvailable, redoAvailable ->
                        canUndo = undoAvailable
                        canRedo = redoAvailable
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (showPreview && xmlMode) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val horizontal = maxWidth > maxHeight && maxWidth >= 600.dp
                    val extent = with(androidx.compose.ui.platform.LocalDensity.current) {
                        (if (horizontal) maxWidth else maxHeight).toPx()
                    }.coerceAtLeast(1f)
                    val drag = Modifier.pointerInput(horizontal, extent) {
                        detectDragGestures { change, amount ->
                            change.consume()
                            splitFraction = (splitFraction + (if (horizontal) amount.x else amount.y) / extent).coerceIn(0.2f, 0.8f)
                        }
                    }
                    val dividerColor = MaterialTheme.colorScheme.outlineVariant
                    if (horizontal) {
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(splitFraction).fillMaxSize()) { editorContent() }
                            Box(Modifier.width(12.dp).fillMaxSize().background(dividerColor).then(drag))
                            XmlPreviewPanel(source, activeFile, workspaceDirectory, Modifier.weight(1f - splitFraction).fillMaxSize()) { showPreview = false }
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(splitFraction).fillMaxSize()) { editorContent() }
                            Box(Modifier.height(12.dp).fillMaxWidth().background(dividerColor).then(drag))
                            XmlPreviewPanel(source, activeFile, workspaceDirectory, Modifier.weight(1f - splitFraction).fillMaxSize()) { showPreview = false }
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) { editorContent() }
            }
            if (showPreview && !xmlMode) FloatingPreviewWindow(
                result = previewResult,
                onClose = { showPreview = false },
                onSelectPreview = { name ->
                    selectedPreviewName = name
                    previewResult = ComposeSourceEngine.parse(source, name)
                },
            )
            if (showFileManager) FileManagerDrawer(
                rootDirectory = workspaceDirectory,
                onOpenFile = { file, contents ->
                    activeFile = file
                    source = contents
                    isDirty = false
                    canUndo = false
                    canRedo = false
                    selectedPreviewName = null
                },
                onFilePathChanged = { previous, updated ->
                    val openPath = activeFile?.canonicalFile?.toPath()
                    val previousPath = previous.canonicalFile.toPath()
                    if (openPath != null && (openPath == previousPath || openPath.startsWith(previousPath))) {
                        activeFile = if (updated == null) {
                            isDirty = true
                            null
                        } else {
                            val relative = previousPath.relativize(openPath)
                            File(updated.canonicalFile.toPath().resolve(relative).toFile().path)
                        }
                    }
                },
                onClose = { showFileManager = false },
            )
        }
    }
    }
}

@Composable
private fun FloatingPreviewWindow(result: PreviewParseResult?, onClose: () -> Unit, onSelectPreview: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availableWidth = maxWidth.value
        val availableHeight = maxHeight.value
        var panelWidth by remember { mutableFloatStateOf(minOf(availableWidth * 0.84f, 360f)) }
        var panelHeight by remember { mutableFloatStateOf(minOf(availableHeight * 0.52f, 420f)) }
        var panelX by remember { mutableFloatStateOf(availableWidth - panelWidth - 12f) }
        var panelY by remember { mutableFloatStateOf(12f) }
        val minWidth = minOf(220f, availableWidth)
        val minHeight = minOf(180f, availableHeight)
        panelWidth = panelWidth.coerceIn(minWidth, availableWidth)
        panelHeight = panelHeight.coerceIn(minHeight, availableHeight)
        panelX = panelX.coerceIn(0f, (availableWidth - panelWidth).coerceAtLeast(0f))
        panelY = panelY.coerceIn(0f, (availableHeight - panelHeight).coerceAtLeast(0f))
        Card(
            modifier = Modifier.offset { IntOffset(panelX.dp.roundToPx(), panelY.dp.roundToPx()) }
                .width(panelWidth.dp).height(panelHeight.dp).zIndex(1f),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(start = 10.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val success = result as? PreviewParseResult.Success
                    Text(
                        success?.entryPoint?.let { it + "()" } ?: "Preview",
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .pointerInput(availableWidth, availableHeight, panelWidth, panelHeight) {
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    panelX = (panelX + drag.x / density).coerceIn(0f, (availableWidth - panelWidth).coerceAtLeast(0f))
                                    panelY = (panelY + drag.y / density).coerceIn(0f, (availableHeight - panelHeight).coerceAtLeast(0f))
                                }
                            },
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                    if (success != null && success.previewEntries.size > 1) {
                        val current = success.previewEntries.indexOf(success.entryPoint).coerceAtLeast(0)
                        androidx.compose.material3.TextButton(
                            onClick = { onSelectPreview(success.previewEntries[(current + 1) % success.previewEntries.size]) },
                        ) { Text("${current + 1}/${success.previewEntries.size} ›") }
                    }
                    Box(
                        Modifier
                            .size(28.dp)
                            .clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("×", style = MaterialTheme.typography.titleMedium)
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (result) {
                        is PreviewParseResult.Success -> {
                            val states = remember(result.states) {
                                result.states.associate { state ->
                                    state.name to mutableStateOf<Any>(
                                        state.initialText ?: state.initialBoolean ?: state.initialValue,
                                    )
                                }
                            }
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ComposePreviewContent(result.content, states)
                            }
                        }
                        is PreviewParseResult.Failure -> Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Preview error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
                            Text("Line ${result.diagnostic.line}, column ${result.diagnostic.column}", style = MaterialTheme.typography.labelSmall)
                            Text(result.diagnostic.message, style = MaterialTheme.typography.bodyMedium)
                        }
                        null -> Text("No preview result", Modifier.padding(16.dp))
                    }
                }
                Box(
                    Modifier.align(Alignment.End).size(24.dp).pointerInput(availableWidth, availableHeight) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            panelWidth = (panelWidth + drag.x / density).coerceIn(minWidth, availableWidth)
                            panelHeight = (panelHeight + drag.y / density).coerceIn(minHeight, availableHeight)
                            panelX = panelX.coerceIn(0f, (availableWidth - panelWidth).coerceAtLeast(0f))
                            panelY = panelY.coerceIn(0f, (availableHeight - panelHeight).coerceAtLeast(0f))
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) { Text("◢", color = MaterialTheme.colorScheme.outline) }
            }
        }
    }
}
