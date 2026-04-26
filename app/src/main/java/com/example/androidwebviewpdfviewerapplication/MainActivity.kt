package com.example.androidwebviewpdfviewerapplication

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.webkit.WebViewAssetLoader

/** Assets are served at: https://appassets.androidplatform.net/assets/frontend/... */
private const val ASSET_HOST = "https://appassets.androidplatform.net"
private const val FRONTEND_BASE = "$ASSET_HOST/assets/frontend"

class MainActivity : ComponentActivity() {

  private lateinit var webView: WebView
  private lateinit var assetLoader: WebViewAssetLoader

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    createNotificationChannel()

    // Serve assets/ over a local https:// domain so ES modules, CORS, and
    // same-origin storage (localStorage / IndexedDB / Cache API) all work.
    assetLoader =
            WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
                    .build()

    webView =
            WebView(this).apply {
              with(settings) {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = true
                domStorageEnabled = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
              }
              // Bridge: JS can call Android.notify(title, body) to post a real OS notification.
              addJavascriptInterface(NotificationBridge(), "Android")
              webViewClient = AppWebViewClient()
              webChromeClient = AppWebChromeClient()
            }

    setContentView(webView)
    webView.loadUrl("$ASSET_HOST/index.html")
  }

  override fun onBackPressed() {
    if (this::webView.isInitialized && webView.canGoBack()) {
      webView.goBack()
    } else {
      super.onBackPressed()
    }
  }

  // ---------------------------------------------------------------------------
  // Notification helpers
  // ---------------------------------------------------------------------------
  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
              NotificationChannel(
                      NOTIF_CHANNEL_ID,
                      "App Notifications",
                      NotificationManager.IMPORTANCE_DEFAULT
              )
      getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
  }

  /** Exposed to JS as window.Android.notify(title, body) */
  private inner class NotificationBridge {
    @JavascriptInterface
    fun notify(title: String, body: String) {
      val notification =
              NotificationCompat.Builder(this@MainActivity, NOTIF_CHANNEL_ID)
                      .setSmallIcon(android.R.drawable.ic_dialog_info)
                      .setContentTitle(title)
                      .setContentText(body)
                      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                      .setAutoCancel(true)
                      .build()

      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                      NotificationManagerCompat.from(this@MainActivity).areNotificationsEnabled()
      ) {
        NotificationManagerCompat.from(this@MainActivity)
                .notify(System.currentTimeMillis().toInt(), notification)
      }
    }
  }

  // ---------------------------------------------------------------------------
  // WebViewClient — asset loading + navigation routing
  // ---------------------------------------------------------------------------
  private inner class AppWebViewClient : WebViewClient() {

    override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
    ): WebResourceResponse? {
      val url = request.url.toString()

      val rewritten =
              if (url == ASSET_HOST || url == "$ASSET_HOST/") {
                "$FRONTEND_BASE/index.html"
              } else {
                url.replace(ASSET_HOST, FRONTEND_BASE)
              }

      return assetLoader.shouldInterceptRequest(Uri.parse(rewritten))
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
      val url = request.url.toString()
      return when {
        url.startsWith("$ASSET_HOST/assets/") -> false
        url.startsWith(ASSET_HOST) -> {
          val path = url.removePrefix(ASSET_HOST).trimEnd('/')
          val assetUrl =
                  if (path.isEmpty() || path == "/") {
                    "$ASSET_HOST/index.html"
                  } else {
                    "$ASSET_HOST$path/index.html"
                  }
          view.loadUrl(assetUrl)
          true
        }
        url.startsWith("https://") || url.startsWith("http://") -> {
          startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
          true
        }
        else -> false
      }
    }
  }

  // ---------------------------------------------------------------------------
  // WebChromeClient — console → Logcat + permission requests
  // ---------------------------------------------------------------------------
  private inner class AppWebChromeClient : WebChromeClient() {
    private val TAG = "WebConsole"

    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
      val text = "[${message.sourceId()}:${message.lineNumber()}] ${message.message()}"
      when (message.messageLevel()) {
        ConsoleMessage.MessageLevel.ERROR -> Log.e(TAG, text)
        ConsoleMessage.MessageLevel.WARNING -> Log.w(TAG, text)
        ConsoleMessage.MessageLevel.DEBUG -> Log.d(TAG, text)
        ConsoleMessage.MessageLevel.TIP -> Log.v(TAG, text)
        else -> Log.i(TAG, text)
      }
      return true
    }

    // Required if you want Web Notifications permission to resolve via the
    // onPermissionRequest path (only relevant if using a real https:// origin
    // with a Service Worker; for our asset-loader origin you use the JS bridge above).
    override fun onPermissionRequest(request: PermissionRequest) {
      // Auto-grant only notification permission; deny everything else by default.
      val granted =
              request.resources
                      .filter {
                        it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID // extend as needed
                      }
                      .toTypedArray()
      if (granted.isNotEmpty()) request.grant(granted) else request.deny()
    }
  }

  companion object {
    private const val NOTIF_CHANNEL_ID = "app_notifications"
  }
}

