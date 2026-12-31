package com.texsafe.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

// 1. 文字選択メニュー：[TS copy]
class ProcessTextCopyActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val text = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        if (!text.isNullOrBlank()) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("TexSafe", text))
            ClipboardStore.enqueue(this, text, fromProcessText = true)
        }

        setResult(RESULT_CANCELED)
        finishWithoutAnimation()
    }

    private fun finishWithoutAnimation() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

// 2. 文字選択メニュー：[TS cut]
class ProcessTextCutActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val text = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        val isReadOnly = intent?.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true) ?: true

        if (!text.isNullOrBlank()) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("TexSafe", text))
            ClipboardStore.enqueue(this, text, fromProcessText = true)
        }

        if (!isReadOnly) {
            val res = Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, "")
            setResult(RESULT_OK, res)
        } else {
            setResult(RESULT_CANCELED)
        }
        finishWithoutAnimation()
    }

    private fun finishWithoutAnimation() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

// 3. 通知バー・裏回収用の一瞬透明画面
class ClipboardCaptureActivity : AppCompatActivity() {
    private var captured = false
    private val handler = Handler(Looper.getMainLooper())
    private val timeoutRunnable = Runnable {
        if (!isFinishing) {
            finishWithoutAnimation()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        // 万が一フォーカスが来なかった場合でも確実に500ms以内に終了させる安全装置
        handler.postDelayed(timeoutRunnable, 500)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !captured) {
            captured = true
            handler.removeCallbacks(timeoutRunnable)
            captureAndFinish()
        }
    }

    private fun captureAndFinish() {
        val source = intent?.getStringExtra("source") ?: "accessibility"
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        var saved = false

        if (clipboard != null && clipboard.hasPrimaryClip()) {
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0) {
                var isSensitive = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    isSensitive = clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) ?: false
                }
                if (!isSensitive) {
                    val text = clip.getItemAt(0)?.coerceToText(this)?.toString()
                    if (!text.isNullOrBlank()) {
                        saved = ClipboardStore.enqueue(this, text, fromProcessText = false)
                    }
                }
            }
        }

        if (source == "notification") {
            val msg = if (saved) "Ｃ履歴に保存しました" else "新しいコピーはありません"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        finishWithoutAnimation()
    }

    private fun finishWithoutAnimation() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}