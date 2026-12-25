package com.techwithkaushik.composeliveeditor.editor

import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

object XmlDiagnostics {
    fun analyze(source: String): List<EditorDiagnostic> {
        if (source.isBlank()) return emptyList()
        val diagnostics = mutableListOf<EditorDiagnostic>()
        fun report(error: SAXParseException, severity: DiagnosticSeverity) {
            val diagnostic = EditorDiagnostic(
                error.message ?: "Malformed XML",
                error.lineNumber.coerceAtLeast(1),
                error.columnNumber.coerceAtLeast(1),
                severity,
                "xml-syntax"
            )
            if (diagnostic !in diagnostics) diagnostics.add(diagnostic)
        }
        try {
            val factory = SAXParserFactory.newInstance()
            factory.isNamespaceAware = true
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            val reader = factory.newSAXParser().xmlReader
            reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
            reader.errorHandler = object : DefaultHandler() {
                override fun warning(e: SAXParseException) = report(e, DiagnosticSeverity.WARNING)
                override fun error(e: SAXParseException) = report(e, DiagnosticSeverity.ERROR)
                override fun fatalError(e: SAXParseException) {
                    report(e, DiagnosticSeverity.ERROR)
                    throw e
                }
            }
            reader.parse(InputSource(StringReader(source)))
        } catch (e: SAXParseException) {
            report(e, DiagnosticSeverity.ERROR)
        } catch (e: Exception) {
            diagnostics.add(EditorDiagnostic("XML validation unavailable: "+(e.message ?: e.javaClass.simpleName),
                1, 1, DiagnosticSeverity.WARNING, "xml-validator"))
        }
        return diagnostics
    }
}
