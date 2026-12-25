package com.techwithkaushik.composeliveeditor.compiler

import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

class PreviewLayoutInflater {
    fun inflate(context: PreviewContext, layoutName: String, parent: ViewGroup? = null): View {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Preview inflation requires the UI thread" }
        require(layoutName.matches(Regex("[a-z][a-z0-9_]*"))) { "Invalid layout resource name" }
        val id = context.resources.getIdentifier(layoutName, "layout", context.packageName)
        require(id != 0) { "Layout not found: ${context.packageName}:layout/$layoutName" }
        return LayoutInflater.from(context).inflate(id, parent, false)
    }
}
