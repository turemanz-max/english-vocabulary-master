package com.master.vocab

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.mediaPlaybackRequiresUserGesture = false

        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(VocabBridge(this), "AndroidBridge")

        webView.loadUrl("file:///android_asset/vocab_master.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    inner class VocabBridge(private val context: Context) {
        private val prefs = context.getSharedPreferences("VocabMasterStorage", Context.MODE_PRIVATE)

        @JavascriptInterface
        fun saveBackup(key: String, jsonValue: String) {
            prefs.edit().putString(key, jsonValue).apply()
        }

        @JavascriptInterface
        fun loadBackup(key: String): String {
            return prefs.getString(key, "") ?: ""
        }

        @JavascriptInterface
        fun playBackgroundQueue(queueJson: String) {
            val intent = Intent(context, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_PLAY
                putExtra(VocabTtsService.EXTRA_QUEUE, queueJson)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        @JavascriptInterface
        fun stopBackgroundQueue() {
            val intent = Intent(context, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
