package com.texsafe.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray

object ClipboardStore {
    private const val PREFS_NAME = "texsafe_clip_store"
    private const val KEY_QUEUE = "pending_queue"
    private const val KEY_LAST_CAPTURED = "last_captured_text"
    private const val KEY_LAST_TS_TEXT = "last_ts_text"
    private const val KEY_LAST_TS_TIME = "last_ts_time"
    private const val KEY_LAST_OWN_OK = "last_own_ok_text"
    private const val KEY_NOTIF_ENABLED = "notif_enabled"
    private const val KEY_BG_MODE = "bg_capture_mode"

    private const val CHANNEL_ID = "texsafe_quick_save"
    private const val NOTIF_ID = 2001

    @Synchronized
    fun enqueue(context: Context, rawText: String, fromProcessText: Boolean): Boolean {
        val text = rawText
        if (text.isBlank()) return false

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()

        if (fromProcessText) {
            editor.putString(KEY_LAST_TS_TEXT, text)
            editor.putLong(KEY_LAST_TS_TIME, System.currentTimeMillis())
        } else {
            val ownOk = prefs.getString(KEY_LAST_OWN_OK, "") ?: ""
            if (text == ownOk) {
                return false
            }
        }

        val lastCaptured = prefs.getString(KEY_LAST_CAPTURED, "") ?: ""
        val arr = JSONArray(prefs.getString(KEY_QUEUE, "[]") ?: "[]")

        val tail = if (arr.length() > 0) arr.optString(arr.length() - 1, "") else ""
        if (text == lastCaptured && text == tail) {
            editor.apply()
            return false
        }
        if (text == lastCaptured && !fromProcessText) {
            editor.apply()
            return false
        }

        arr.put(text)
        editor.putString(KEY_QUEUE, arr.toString())
        editor.putString(KEY_LAST_CAPTURED, text)
        editor.apply()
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

    fun wasRecentlyProcessedByTS(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val tsTime = prefs.getLong(KEY_LAST_TS_TIME, 0L)
        return System.currentTimeMillis() - tsTime < 2500L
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

    fun isNotificationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_NOTIF_ENABLED, false)
    }

    fun setNotificationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_NOTIF_ENABLED, enabled).apply()
    }

    fun getBgMode(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_BG_MODE, "off") ?: "off"
    }

    fun setBgMode(context: Context, mode: String) {
        val safeMode = when (mode) {
            "copy", "both" -> mode
            else -> "off"
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_BG_MODE, safeMode).apply()
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun syncNotificationState(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (!isNotificationEnabled(context) || !hasNotificationPermission(context)) {
            nm.cancel(NOTIF_ID)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Ｃ履歴クイック保存",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "通知バーからワンタップでクリップボードをＣ履歴へ保存します"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val captureIntent = Intent(context, ClipboardCaptureActivity::class.java).apply {
            putExtra("source", "notification")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
        }

        val optionsBundle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic().apply {
                setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
                if (Build.VERSION.SDK_INT >= 35) {
                    setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                }
            }.toBundle()
        } else {
            null
        }

        val capturePi = PendingIntent.getActivity(
            context,
            2001,
            captureIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            optionsBundle
        )

        val openIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPi = PendingIntent.getActivity(
            context,
            2002,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_texsafe)
            .setContentTitle("TexSafe")
            .setContentText("タップで今コピーしている文字をＣ履歴へ保存")
            .setContentIntent(capturePi)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Ｃ履歴へ保存", capturePi)
            .addAction(0, "開く", openPi)
            .build()

        nm.notify(NOTIF_ID, notification)
    }
}
