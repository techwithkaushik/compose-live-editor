package com.techwithkaushik.composeliveeditor.compiler

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import java.lang.reflect.InvocationTargetException

/** Uses the library's own widget inflater when the selected theme requests one. */
class PreviewWidgetFactory(private val context: PreviewContext) : LayoutInflater.Factory2 {
    private val delegate: Any? by lazy {
        val attr = context.resources.getIdentifier("viewInflaterClass", "attr", context.packageName)
        val selected = if (attr != 0) {
            val values = context.obtainStyledAttributes(intArrayOf(attr))
            try { values.getString(0) } finally { values.recycle() }
        } else null
        val name = selected?.takeIf { it.isNotBlank() } ?: "androidx.appcompat.app.AppCompatViewInflater"
        val type = try {
            Class.forName(name, true, context.classLoader)
        } catch (missing: ClassNotFoundException) {
            if (selected != null) throw missing
            return@lazy null
        }
        type.getDeclaredConstructor().newInstance()
    }

    override fun onCreateView(name: String, context: Context, attrs: AttributeSet): View? =
        onCreateView(null, name, context, attrs)

    override fun onCreateView(parent: View?, name: String, context: Context, attrs: AttributeSet): View? {
        if (name in setOf("fragment", "include", "merge", "ViewStub")) return null
        val inflater = delegate ?: return null
        val method = inflater.javaClass.getMethod(
            "createView", View::class.java, String::class.java, Context::class.java,
            AttributeSet::class.java, Boolean::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!
        )
        return try {
            method.invoke(inflater, parent, name, context, attrs, false, true, true, true) as? View
        } catch (failure: InvocationTargetException) {
            throw android.view.InflateException("Library widget inflation failed: $name", failure.targetException)
        }
    }
}
