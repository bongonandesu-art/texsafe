package com.texsafe.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

class TexSafeAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastTriggerTime = 0L
    private var hadImeVisible = false
    private var pendingCaptureRunnable: Runnable? = null

    private val copyKeywords = listOf(
        "コピー", "切取り", "切り取り", "リンクをコピー", "urlをコピー", "copy", "cut"
    )
    private val toastKeywords = listOf(
        "クリップボードにコピー", "コピーしました", "copied to clipboard"
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val mode = ClipboardStore.getBgMode(this)
        if (mode == "off") return

        // 自アプリの操作・透明CaptureActivity自身によるイベントは無視（無限ループ防止）
        val pkg = event.packageName?.toString() ?: ""
        if (pkg == packageName) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_CONTEXT_CLICKED -> {
                if (isCopyOrCutClick(event)) {
                    scheduleCapture(180L)
                }
            }

            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                val combined = buildString {
                    event.text?.forEach { append(it).append(' ') }
                }.lowercase()
                if (toastKeywords.any { combined.contains(it) }) {
                    scheduleCapture(150L)
                }
            }

            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val hasImeNow = checkImeVisible()
                if (mode == "both" && hadImeVisible && !hasImeNow) {
                    scheduleCapture(260L)
                }
                hadImeVisible = hasImeNow
            }
        }
    }

    private fun isCopyOrCutClick(event: AccessibilityEvent): Boolean {
        // 1. イベント自体のテキスト／説明をチェック（長文誤爆防止のため25文字以内）
        event.text?.forEach { cs ->
            val s = cs.toString().trim().lowercase()
            if (s.length <= 25 && copyKeywords.any { s == it || s.contains(it) }) {
                return true
            }
        }
        val desc = event.contentDescription?.toString()?.trim()?.lowercase() ?: ""
        if (desc.isNotEmpty() && desc.length <= 25 && copyKeywords.any { desc == it || desc.contains(it) }) {
            return true
        }

        // 2. タップされたノードおよび子ノードのラベルをチェック
        val source = event.source ?: return false
        return checkNodeTree(source, 0)
    }

    private fun checkNodeTree(node: AccessibilityNodeInfo?, depth: Int): Boolean {
        if (node == null || depth > 2) return false
        val txt = node.text?.toString()?.trim()?.lowercase() ?: ""
        if (txt.isNotEmpty() && txt.length <= 25 && copyKeywords.any { txt == it || txt.contains(it) }) {
            return true
        }
        val desc = node.contentDescription?.toString()?.trim()?.lowercase() ?: ""
        if (desc.isNotEmpty() && desc.length <= 25 && copyKeywords.any { desc == it || desc.contains(it) }) {
            return true
        }
        for (i in 0 until node.childCount) {
            if (checkNodeTree(node.getChild(i), depth + 1)) {
                return true
            }
        }
        return false
    }

    private fun checkImeVisible(): Boolean {
        return try {
            windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        } catch (e: Exception) {
            false
        }
    }

    private fun scheduleCapture(delayMs: Long) {
        val now = System.currentTimeMillis()
        if (now - lastTriggerTime < 1200L) return
        if (ClipboardStore.wasRecentlyProcessedByTS(this)) return

        lastTriggerTime = now
        pendingCaptureRunnable?.let { handler.removeCallbacks(it) }

        val runnable = Runnable {
            if (ClipboardStore.wasRecentlyProcessedByTS(this)) return@Runnable
            try {
                val intent = Intent(this, ClipboardCaptureActivity::class.java).apply {
                    putExtra("source", "accessibility")
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
                }
                startActivity(intent)
            } catch (e: Exception) {}
        }
        pendingCaptureRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    override fun onInterrupt() {
        pendingCaptureRunnable?.let { handler.removeCallbacks(it) }
    }
}