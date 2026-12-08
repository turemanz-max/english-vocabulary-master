package com.master.vocab

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private var fgTts: TextToSpeech? = null
    private var isFgTtsReady = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        volumeControlStream = AudioManager.STREAM_MUSIC
        fgTts = TextToSpeech(this, this)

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

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isFgTtsReady = true
            fgTts?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            fgTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    notifyJsTtsDone()
                }
                override fun onError(utteranceId: String?) {
                    notifyJsTtsDone()
                }
            })
        }
    }

    private fun notifyJsTtsDone() {
        runOnUiThread {
            webView.evaluateJavascript("if(window.onNativeTtsDone) window.onNativeTtsDone();", null)
        }
    }

    override fun onDestroy() {
        fgTts?.stop()
        fgTts?.shutdown()
        super.onDestroy()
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
        fun speakNative(text: String, lang: String, rate: Float) {
            runOnUiThread {
                if (!isFgTtsReady || fgTts == null) {
                    notifyJsTtsDone()
                    return@runOnUiThread
                }
                val locale = if (lang.startsWith("ko")) Locale.KOREAN else Locale.US
                fgTts?.language = locale
                fgTts?.setSpeechRate(rate)
                val params = Bundle()
                val res = fgTts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "fg_utt_${System.currentTimeMillis()}")
                if (res == TextToSpeech.ERROR) {
                    notifyJsTtsDone()
                }
            }
        }

        @JavascriptInterface
        fun stopNative() {
            runOnUiThread {
                fgTts?.stop()
            }
        }

        @JavascriptInterface
        fun playBackgroundQueue(queueJson: String, loopAll: Boolean) {
            val intent = Intent(context, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_PLAY
                putExtra(VocabTtsService.EXTRA_QUEUE, queueJson)
                putExtra(VocabTtsService.EXTRA_LOOP_ALL, loopAll)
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
