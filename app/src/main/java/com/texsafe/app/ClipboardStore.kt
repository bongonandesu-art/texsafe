package com.texsafe.app

import android.content.Context
import org.json.JSONArray

object ClipboardStore {
    private const val PREFS_NAME = "texsafe_clip_store"
    private const val KEY_QUEUE = "pending_queue"
    private const val KEY_LAST_CAPTURED = "last_captured_text"
    private const val KEY_LAST_OWN_OK = "last_own_ok_text"

    @Synchronized
    fun enqueue(context: Context, text: String): Boolean {
        if (text.isBlank()) return false

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastCaptured = prefs.getString(KEY_LAST_CAPTURED, "") ?: ""
        val arr = JSONArray(prefs.getString(KEY_QUEUE, "[]") ?: "[]")

        val tail = if (arr.length() > 0) arr.optString(arr.length() - 1, "") else ""
        if (text == lastCaptured && text == tail) {
            return false
        }

        arr.put(text)
        prefs.edit()
            .putString(KEY_QUEUE, arr.toString())
            .putString(KEY_LAST_CAPTURED, text)
            .apply()
        return true
    }

    @Synchronized
    fun drainQueue(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_QUEUE, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val result = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optString(i, "")
            if (item.isNotBlank()) {
                result.add(item)
            }
        }
        if (result.isNotEmpty()) {
            prefs.edit().putString(KEY_QUEUE, "[]").apply()
        }
        return result
    }

    fun markOwnOkCopy(context: Context, text: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_LAST_OWN_OK, text)
            .putString(KEY_LAST_CAPTURED, text)
            .apply()
    }

    fun isOwnOkCopy(context: Context, text: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return text == (prefs.getString(KEY_LAST_OWN_OK, "") ?: "")
    }
}
