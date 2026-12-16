package com.nasrii0133.anla.export

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.core.content.ContextCompat

object ClipboardHelper {

    fun copyText(context: Context, label: String, text: String): Boolean {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return false

        val clipboardManager = ContextCompat.getSystemService(
            context,
            ClipboardManager::class.java
        ) ?: return false

        val clip = ClipData.newPlainText(label, cleaned)
        clipboardManager.setPrimaryClip(clip)
        return true
    }
}
