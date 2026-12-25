package com.techwithkaushik.composeliveeditor.editor

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.lang.diagnostic.Quickfix
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import org.eclipse.tm4e.core.registry.IThemeSource

/** Command bridge from the Compose toolbar to the native Sora editor view. */
class SoraEditorController {
    private var editor: CodeEditor? = null
    internal var suppressContentChanges: Boolean = false

    internal fun attach(value: CodeEditor) {
        editor = value
    }

    internal fun detach(value: CodeEditor) {
        if (editor === value) editor = null
    }

    fun cursorOffset(): Int = editor?.cursor?.left ?: 0

    fun goToLine(line: Int) {
        editor?.let { it.setSelection((line - 1).coerceIn(0, it.text.lineCount - 1), 0) }
    }

    fun undo() {
        editor?.takeIf { it.canUndo() }?.undo()
    }

    fun redo() {
        editor?.takeIf { it.canRedo() }?.redo()
    }

    fun canUndo(): Boolean = editor?.canUndo() == true

    fun canRedo(): Boolean = editor?.canRedo() == true
}

/** Hosts Sora's native Kotlin highlighting, completion window and diagnostic quick-fix UI. */
@Composable
fun SoraCodeEditor(
    source: String,
    onSourceChange: (String) -> Unit,
    diagnostics: List<EditorDiagnostic>,
    darkTheme: Boolean,
    controller: SoraEditorController,
    onHistoryChanged: (canUndo: Boolean, canRedo: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    xmlMode: Boolean = false,
    xmlKeywords: Array<String> = emptyArray(),
) {
    val currentXmlKeywords = rememberUpdatedState(xmlKeywords)
    val currentOnSourceChange = rememberUpdatedState(onSourceChange)
    val currentDiagnostics = rememberUpdatedState(diagnostics)
    val currentDarkTheme = rememberUpdatedState(darkTheme)
    val currentOnHistoryChanged = rememberUpdatedState(onHistoryChanged)

    key(xmlMode) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            KotlinTextMateSupport.initialize(context)
            CodeEditor(context).apply {
                typefaceText = Typeface.MONOSPACE
                textSizePx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    13f,
                    context.resources.displayMetrics,
                )
                setUndoEnabled(true)
                controller.attach(this)
                setText(source)
                val kotlinLanguage = TextMateLanguage.create(if (xmlMode) "text.xml" else "source.kotlin", true).apply {
                    // TextMate contributes document identifiers; this catalog adds Kotlin
                    // and Compose APIs so completion works before a symbol is imported.
                    setCompleterKeywords(if (xmlMode) xmlKeywords else ComposeEditorLanguageTools.completionKeywords())
                    setAutoCompleteEnabled(true)
                }
                setEditorLanguage(kotlinLanguage)
                colorScheme = KotlinTextMateSupport.colorScheme(currentDarkTheme.value)
                setLineNumberEnabled(true)
                setHighlightCurrentLine(true)
                setHighlightCurrentBlock(true)
                setTabWidth(4)
                setDiagnostics(buildDiagnostics(this, currentDiagnostics.value, currentXmlKeywords.value))
                currentOnHistoryChanged.value(canUndo(), canRedo())
                fun refreshXmlCompletion() {
                    if (xmlMode) kotlinLanguage.setCompleterKeywords(
                        XmlContextCompletion.filter(text.toString(), cursor.left, currentXmlKeywords.value)
                    )
                }
                subscribeAlways<SelectionChangeEvent> { refreshXmlCompletion() }
                var assistingXml = false
                var previousXmlSource = source
                subscribeAlways<ContentChangeEvent> {
                    if (xmlMode && !assistingXml && !controller.suppressContentChanges) {
                        val latest = text.toString()
                        val old = previousXmlSource
                        val offset = latest.indices.firstOrNull { it >= old.length || latest[it] != old[it] } ?: latest.length
                        if (latest.length == old.length + 1 && offset < latest.length &&
                            latest.removeRange(offset, offset + 1) == old && latest[offset] in charArrayOf('>', '\n')) {
                            val planned = if (latest[offset] == '>') XmlEditingAssist.closeTag(latest, offset + 1) else XmlEditingAssist.newline(latest, offset + 1)
                            planned?.let { edit ->
                                assistingXml = true
                                try {
                                    val position = text.indexer.getCharPosition(edit.offset)
                                    text.insert(position.line, position.column, edit.text)
                                    val target = text.indexer.getCharPosition(edit.cursor)
                                    setSelection(target.line, target.column)
                                } finally { assistingXml = false }
                            }
                        }
                    }
                    previousXmlSource = text.toString()
                    refreshXmlCompletion()
                    if (!controller.suppressContentChanges) {
                        currentOnSourceChange.value(text.toString())
                    }
                    currentOnHistoryChanged.value(canUndo(), canRedo())
                }
            }
        },
        update = { editor ->
            if (editor.text.toString() != source) {
                // Reset history when switching files without marking the newly opened file dirty.
                controller.suppressContentChanges = true
                try {
                    editor.setUndoEnabled(false)
                    editor.setText(source)
                    editor.setUndoEnabled(true)
                } finally {
                    controller.suppressContentChanges = false
                }
                currentOnHistoryChanged.value(editor.canUndo(), editor.canRedo())
            }
            if (editor.colorScheme !is TextMateColorScheme ||
                KotlinTextMateSupport.isDarkTheme != currentDarkTheme.value
            ) {
                editor.colorScheme = KotlinTextMateSupport.colorScheme(currentDarkTheme.value)
            }
            if (xmlMode) (editor.editorLanguage as? TextMateLanguage)?.setCompleterKeywords(XmlContextCompletion.filter(editor.text.toString(), editor.cursor.left, xmlKeywords))
            editor.setDiagnostics(buildDiagnostics(editor, currentDiagnostics.value, xmlKeywords))
        },
        onRelease = { editor ->
            controller.detach(editor)
            editor.release()
        },
    )
    }
}

private object KotlinTextMateSupport {
    @Volatile
    private var initialized = false

    @Volatile
    var isDarkTheme: Boolean = false
        private set

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return

        FileProviderRegistry.getInstance().addFileProvider(
            AssetsFileResolver(context.applicationContext.assets),
        )
        val registry = ThemeRegistry.getInstance()
        listOf("darcula", "quietlight").forEach { name ->
            val path = "textmate/$name.json"
            registry.loadTheme(
                ThemeModel(
                    IThemeSource.fromInputStream(
                        FileProviderRegistry.getInstance().tryGetInputStream(path),
                        path,
                        null,
                    ),
                    name,
                ).apply {
                    isDark = name == "darcula"
                },
            )
        }
        registry.setTheme("quietlight")
        GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
        initialized = true
    }

    @Synchronized
    fun colorScheme(dark: Boolean): TextMateColorScheme {
        val name = if (dark) "darcula" else "quietlight"
        if (isDarkTheme != dark) {
            ThemeRegistry.getInstance().setTheme(name)
            isDarkTheme = dark
        }
        return TextMateColorScheme.create(ThemeRegistry.getInstance())
    }
}

private fun buildDiagnostics(
    editor: CodeEditor,
    diagnostics: List<EditorDiagnostic>,
    xmlKeywords: Array<String> = emptyArray(),
): DiagnosticsContainer {
    val content = editor.text
    return DiagnosticsContainer().apply {
        val regions = diagnostics.mapNotNull { diagnostic ->
            if (content.lineCount == 0) return@mapNotNull null
            val lineIndex = (diagnostic.line - 1).coerceIn(0, content.lineCount - 1)
            val lineStart = content.getCharIndex(lineIndex, 0)
            val lineLength = content.getColumnCount(lineIndex)
            val start = (lineStart + diagnostic.column - 1).coerceIn(lineStart, lineStart + lineLength)
            val end = (start + 1).coerceAtMost(lineStart + lineLength)
            if (start == end) return@mapNotNull null

            val importCandidates = when {
                diagnostic.ruleId.startsWith("missing-import:") ->
                    listOf(diagnostic.ruleId.removePrefix("missing-import:"))
                diagnostic.ruleId.startsWith("ambiguous-import:") ->
                    diagnostic.ruleId.removePrefix("ambiguous-import:").split("|").filter(String::isNotBlank)
                else -> emptyList()
            }
            val quickfixes = importCandidates.map { qualifiedName ->
                Quickfix(
                    "Import " + qualifiedName.substringAfterLast('.'),
                    fixAction = Runnable { insertImport(editor, qualifiedName) },
                )
            }
            val xmlFixes = XmlQuickFixes.suggest(content.toString(), diagnostic, xmlKeywords).map { fix ->
                Quickfix("Replace with " + fix.replacement, fixAction = Runnable {
                    val latest = editor.text.toString()
                    if (fix.end <= latest.length && latest.substring(fix.start, fix.end) == fix.original) {
                        val start = editor.text.indexer.getCharPosition(fix.start)
                        val end = editor.text.indexer.getCharPosition(fix.end)
                        editor.text.replace(start.line, start.column, end.line, end.column, fix.replacement)
                    }
                })
            }
            val allFixes = (quickfixes + xmlFixes).ifEmpty { null }

            DiagnosticRegion(
                start,
                end,
                when (diagnostic.severity) {
                    DiagnosticSeverity.ERROR -> DiagnosticRegion.SEVERITY_ERROR
                    DiagnosticSeverity.WARNING -> DiagnosticRegion.SEVERITY_WARNING
                    DiagnosticSeverity.INFO -> DiagnosticRegion.SEVERITY_TYPO
                },
                diagnostic.ruleId.hashCode().toLong(),
                DiagnosticDetail(diagnostic.message, quickfixes = allFixes),
            )
        }
        addDiagnostics(regions)
    }
}

/**
 * Adds a missing import in lexical order without replacing existing source lines.
 * Existing package declarations and blank-line separation are preserved.
 */
private fun insertImport(editor: CodeEditor, qualifiedName: String) {
    val content = editor.text
    val importLine = "import $qualifiedName"
    val source = content.toString()
    val lines = source.split('\n')

    if (lines.any { it.trim() == importLine }) return

    val importEntries = lines.mapIndexedNotNull { index, line ->
        val trimmed = line.trim()
        if (trimmed.startsWith("import ")) index to trimmed else null
    }

    val firstGreaterImport = importEntries.firstOrNull { (_, existing) ->
        existing.substringAfter("import ") > qualifiedName
    }

    if (firstGreaterImport != null) {
        // Insert at the start of the first lexically greater import.
        content.insert(firstGreaterImport.first, 0, "$importLine\n")
        return
    }

    val lastImportIndex = importEntries.lastOrNull()?.first
    if (lastImportIndex != null) {
        // Insert after the last import, before the line separator already in the buffer.
        val column = content.getColumnCount(lastImportIndex)
        content.insert(lastImportIndex, column, "\n$importLine")
        return
    }

    val packageIndex = lines.indexOfFirst { it.trimStart().startsWith("package ") }
    if (packageIndex >= 0) {
        val column = content.getColumnCount(packageIndex)
        content.insert(packageIndex, column, "\n\n$importLine")
    } else {
        // No package/import section: add the import at the beginning, preserving all code.
        content.insert(0, 0, "$importLine\n")
    }
}
