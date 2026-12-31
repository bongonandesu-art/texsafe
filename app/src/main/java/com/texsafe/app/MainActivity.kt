package com.texsafe.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var isPageLoaded = false

    private var pendingReboot = false
    private var pendingSharedText: String? = null
    private var pendingClipboardCheck = false

    companion object {
        private const val REQ_POST_NOTIFICATIONS = 1001
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)

        @Suppress("DEPRECATION")
        window.statusBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.BLACK

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        val rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
            }
            addJavascriptInterface(AndroidBridge(), "AndroidBridge")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    isPageLoaded = true
                    flushPendingEvents()
                }
            }
        }

        rootLayout.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootLayout)

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        checkDeviceReboot()
        handleIntent(intent)

        // 常駐通知がON設定なら表示を復帰
        ClipboardStore.syncNotificationState(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isPageLoaded) {
                    webView.evaluateJavascript("window.texSafeOnBackPressed && window.texSafeOnBackPressed();", null)
                } else {
                    moveTaskToBack(true)
                }
            }
        })

        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (isPageLoaded) {
            // 設定画面（ユーザー補助や通知許可）から戻った時に状態を最新化
            webView.evaluateJavascript("window.texSafeSyncNativeStatus && window.texSafeSyncNativeStatus();", null)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            ClipboardStore.syncNotificationState(this)
            webView.post {
                if (isPageLoaded) {
                    flushClipboardQueueAndCurrent()
                } else {
                    pendingClipboardCheck = true
                }
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            ClipboardStore.setNotificationEnabled(this, granted)
            ClipboardStore.syncNotificationState(this)
            if (isPageLoaded) {
                webView.evaluateJavascript("window.texSafeSyncNativeStatus && window.texSafeSyncNativeStatus();", null)
            }
        }
    }

    private fun checkDeviceReboot() {
        val currentBootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val prefs = getSharedPreferences("texsafe_native_prefs", Context.MODE_PRIVATE)
        val savedBootTime = prefs.getLong("last_boot_time", -1L)

        if (savedBootTime != -1L && abs(currentBootTime - savedBootTime) > 10_000L) {
            pendingReboot = true
        }
        prefs.edit().putLong("last_boot_time", currentBootTime).apply()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                pendingSharedText = shared
                if (isPageLoaded) {
                    flushPendingEvents()
                }
            }
        }
    }

    private fun flushPendingEvents() {
        if (!isPageLoaded) return

        if (pendingReboot) {
            pendingReboot = false
            webView.evaluateJavascript("window.texSafeHandleDeviceReboot && window.texSafeHandleDeviceReboot();", null)
        }

        val shared = pendingSharedText
        if (shared != null) {
            pendingSharedText = null
            val quoted = JSONObject.quote(shared)
            webView.evaluateJavascript("window.texSafeReceiveSharedText && window.texSafeReceiveSharedText($quoted);", null)
        }

        if (pendingClipboardCheck) {
            pendingClipboardCheck = false
            flushClipboardQueueAndCurrent()
        }
    }

    private fun flushClipboardQueueAndCurrent() {
        // 1. TS copy / TS cut / 通知保存 / 裏回収が貯めたキューを古い順に流し込む
        val queued = ClipboardStore.drainQueue(this)
        if (queued.isNotEmpty()) {
            val jsonArr = JSONArray(queued).toString()
            webView.evaluateJavascript("window.texSafeReceiveClipboardBatch && window.texSafeReceiveClipboardBatch($jsonArr);", null)
        }

        // 2. 最後に復帰時点の最新クリップボード1件もチェック（方法A）
        readAndDispatchCurrentClipboard()
    }

    private fun readAndDispatchCurrentClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        if (!clipboard.hasPrimaryClip()) return

        val clip = clipboard.primaryClip ?: return
        if (clip.itemCount <= 0) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val isSensitive = clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) ?: false
            if (isSensitive) return
        }

        val text = clip.getItemAt(0)?.coerceToText(this)?.toString()
        if (!text.isNullOrBlank()) {
            if (ClipboardStore.isOwnOkCopy(this, text)) return
            val quoted = JSONObject.quote(text)
            webView.evaluateJavascript("window.texSafeReceiveClipboard && window.texSafeReceiveClipboard($quoted);", null)
        }
    }

    private fun isAccessibilityPermissionGranted(): Boolean {
        val expectedComponent = "$packageName/${TexSafeAccessibilityService::class.java.name}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            if (splitter.next().equals(expectedComponent, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun closeApp() {
            runOnUiThread {
                moveTaskToBack(true)
            }
        }

        @JavascriptInterface
        fun copyToClipboard(text: String): Boolean {
            return try {
                ClipboardStore.markOwnOkCopy(this@MainActivity, text)
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("TexSafe", text)
                clipboard.setPrimaryClip(clip)
                true
            } catch (e: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String {
            return try {
                val pInfo = packageManager.getPackageInfo(packageName, 0)
                pInfo.versionName ?: "2.5"
            } catch (e: Exception) {
                "2.5"
            }
        }

        @JavascriptInterface
        fun getNativeStatus(): String {
            val obj = JSONObject()
            obj.put("notifEnabled", ClipboardStore.isNotificationEnabled(this@MainActivity))
            obj.put("notifGranted", ClipboardStore.hasNotificationPermission(this@MainActivity))
            obj.put("bgMode", ClipboardStore.getBgMode(this@MainActivity))
            obj.put("a11yGranted", isAccessibilityPermissionGranted())
            return obj.toString()
        }

        @JavascriptInterface
        fun setNotificationEnabled(enabled: Boolean) {
            runOnUiThread {
                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        ActivityCompat.requestPermissions(
                            this@MainActivity,
                            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                            REQ_POST_NOTIFICATIONS
                        )
                        return@runOnUiThread
                    }
                }
                ClipboardStore.setNotificationEnabled(this@MainActivity, enabled)
                ClipboardStore.syncNotificationState(this@MainActivity)
                webView.evaluateJavascript("window.texSafeSyncNativeStatus && window.texSafeSyncNativeStatus();", null)
            }
        }

        @JavascriptInterface
        fun setBgCaptureMode(mode: String) {
            ClipboardStore.setBgMode(this@MainActivity, mode)
            runOnUiThread {
                webView.evaluateJavascript("window.texSafeSyncNativeStatus && window.texSafeSyncNativeStatus();", null)
            }
        }

        @JavascriptInterface
        fun openAccessibilitySettings() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (e: Exception) {}
            }
        }
    }
}
